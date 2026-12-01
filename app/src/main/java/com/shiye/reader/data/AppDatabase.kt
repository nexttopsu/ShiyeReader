package com.shiye.reader.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** registry.json 里的一条记录 */
data class DbEntry(
    val id: String,
    val displayName: String,
    val fileName: String,
    val sizeBytes: Long,
    val articleCount: Int,
    val importedAt: String,
    val userVersion: Int
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("displayName", displayName)
        put("fileName", fileName)
        put("sizeBytes", sizeBytes)
        put("articleCount", articleCount)
        put("importedAt", importedAt)
        put("userVersion", userVersion)
    }

    companion object {
        fun fromJson(o: JSONObject): DbEntry = DbEntry(
            id = o.optString("id"),
            displayName = o.optString("displayName", "未命名数据库"),
            fileName = o.optString("fileName"),
            sizeBytes = o.optLong("sizeBytes"),
            articleCount = o.optInt("articleCount"),
            importedAt = o.optString("importedAt"),
            userVersion = o.optInt("userVersion")
        )
    }
}

/** 当前打开的数据库句柄 */
class DbHandle(val entry: DbEntry, val db: SQLiteDatabase) {
    fun closeQuietly() {
        runCatching { db.close() }
    }
}

/**
 * 手写的数据库层（不用 Room）：
 * - 每个导入的库是一个独立文件，放在 filesDir/db/<uuid>.db
 * - registry.json 记录所有库 + 当前使用的库
 * - 用 MutableStateFlow<DbHandle?> 广播「当前库」变化，UI 订阅即可，不重启进程
 *
 * 注意：外部生成的库没有 room_master_table，Room 无法校验完整性，所以这里
 * 直接用 SQLiteDatabase.openDatabase(..., OPEN_READWRITE)（不能用 OPEN_READONLY，
 * 否则 WAL 文件无法创建 -shm 会报 unable to open database file）。
 */
object AppDatabase {

    private const val TAG = "AppDatabase"

    private lateinit var appContext: Context
    private val ioMutex = Mutex()

    val dir: File
        get() = File(appContext.filesDir, "db").apply { if (!exists()) mkdirs() }

    val registryFile: File get() = File(dir, "registry.json")

    private val _handle = MutableStateFlow<DbHandle?>(null)
    val handle: StateFlow<DbHandle?> = _handle.asStateFlow()

    private val _entries = MutableStateFlow<List<DbEntry>>(emptyList())
    val entries: StateFlow<List<DbEntry>> = _entries.asStateFlow()

    private val _currentId = MutableStateFlow<String?>(null)
    val currentId: StateFlow<String?> = _currentId.asStateFlow()

    /** 数据变更信号：删除/撤销/导入后自增，列表据此做增量刷新 */
    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    @Volatile
    private var initialized = false

    fun attach(context: Context) {
        if (!::appContext.isInitialized) {
            appContext = context.applicationContext
        }
    }

    fun bump() {
        _revision.value = _revision.value + 1
    }

    fun clearError() {
        _lastError.value = null
    }

    /** 启动时调用：读 registry，打开上次使用的库 */
    suspend fun initialize() = ioMutex.withLock {
        withContext(Dispatchers.IO) {
            if (initialized) return@withContext
            initialized = true
            val registry = readRegistry()
            _entries.value = registry.entries
            _currentId.value = registry.currentId
            val entry = registry.entries.firstOrNull { it.id == registry.currentId }
                ?: registry.entries.firstOrNull()
            if (entry == null) {
                _handle.value = null
                _currentId.value = null
                return@withContext
            }
            openEntryLocked(entry)
        }
    }

    /** 切换当前库：先关旧连接，再开新连接，然后广播 */
    suspend fun switchTo(id: String): Result<Unit> = ioMutex.withLock {
        withContext(Dispatchers.IO) {
            val entry = _entries.value.firstOrNull { it.id == id }
                ?: return@withContext Result.failure(IllegalStateException("该数据库已不存在"))
            _busy.value = true
            try {
                // 切换后所有页面回到干净状态：先关闭现有句柄并清空
                _handle.value?.closeQuietly()
                _handle.value = null
                val ok = openEntryLocked(entry)
                if (ok.isSuccess) {
                    _currentId.value = entry.id
                    writeRegistry()
                    bump()
                    _lastError.value = null
                }
                ok
            } finally {
                _busy.value = false
            }
        }
    }

    private fun openEntryLocked(entry: DbEntry): Result<Unit> {
        val file = File(dir, entry.fileName)
        if (!file.exists()) {
            _handle.value = null
            _lastError.value = "数据库文件已丢失"
            return Result.failure(IllegalStateException("数据库文件已丢失"))
        }
        return try {
            val db = openReadWrite(file)
            _handle.value = DbHandle(entry, db)
            _currentId.value = entry.id
            _lastError.value = null
            Result.success(Unit)
        } catch (e: Exception) {
            Log.w(TAG, "open failed: ${entry.fileName}", e)
            _handle.value = null
            _lastError.value = "数据库被占用或已损坏，无法读取"
            Result.failure(e)
        }
    }

    /** 打开一个外部导入的库；首次打开顺手把 journal_mode 从 WAL 拉回 DELETE */
    private fun openReadWrite(file: File): SQLiteDatabase {
        val db = SQLiteDatabase.openDatabase(
            file.absolutePath,
            null,
            SQLiteDatabase.OPEN_READWRITE
        )
        // 失败可忽略：只读介质或已被其他连接占用
        runCatching {
            db.rawQuery("PRAGMA journal_mode=DELETE", null).use { it.moveToFirst() }
        }
        return db
    }

    suspend fun addEntry(entry: DbEntry) = ioMutex.withLock {
        withContext(Dispatchers.IO) {
            _entries.value = _entries.value.filterNot { it.id == entry.id } + entry
            writeRegistry()
        }
    }

    suspend fun updateArticleCount(id: String, count: Int) = ioMutex.withLock {
        withContext(Dispatchers.IO) {
            _entries.value = _entries.value.map { if (it.id == id) it.copy(articleCount = count) else it }
            writeRegistry()
        }
    }

    suspend fun removeEntry(id: String): Result<Unit> = ioMutex.withLock {
        withContext(Dispatchers.IO) {
            if (_currentId.value == id) {
                return@withContext Result.failure<Unit>(IllegalStateException("请先切换到其他数据库"))
            }
            val entry = _entries.value.firstOrNull { it.id == id }
                ?: return@withContext Result.failure<Unit>(IllegalStateException("该数据库已不存在"))
            File(dir, entry.fileName).delete()
            _entries.value = _entries.value.filterNot { it.id == id }
            writeRegistry()
            Result.success(Unit)
        }
    }

    fun findEntry(id: String): DbEntry? = _entries.value.firstOrNull { it.id == id }

    private fun readRegistry(): Registry {
        val file = registryFile
        if (!file.exists()) return Registry(null, emptyList())
        return runCatching {
            val root = JSONObject(file.readText())
            val arr = root.optJSONArray("entries") ?: JSONArray()
            val list = (0 until arr.length()).mapNotNull { i ->
                arr.optJSONObject(i)?.let { DbEntry.fromJson(it) }
            }
            Registry(root.optString("current", null), list)
        }.getOrElse {
            Log.w(TAG, "registry.json 解析失败，按空库处理", it)
            Registry(null, emptyList())
        }
    }

    private fun writeRegistry() {
        val root = JSONObject().apply {
            put("current", _currentId.value ?: JSONObject.NULL)
            put("entries", JSONArray().apply { _entries.value.forEach { put(it.toJson()) } })
        }
        runCatching {
            val tmp = File(dir, "registry.json.tmp")
            tmp.writeText(root.toString(2))
            if (registryFile.exists()) registryFile.delete()
            tmp.renameTo(registryFile)
        }.onFailure { Log.e(TAG, "写入 registry 失败", it) }
    }

    fun newId(): String = UUID.randomUUID().toString()

    private data class Registry(val currentId: String?, val entries: List<DbEntry>)
}
