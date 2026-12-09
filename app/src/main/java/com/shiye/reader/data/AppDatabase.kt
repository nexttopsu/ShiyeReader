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
import java.io.FileOutputStream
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

    /**
     * 磁盘上存在、但没有登记在 registry.json 里的库文件（多半是 registry 写入中断留下的）。
     * 数据库页据此提示「发现 N 个未登记的库」，让用户能一键恢复。
     */
    private val _orphans = MutableStateFlow<List<String>>(emptyList())
    val orphans: StateFlow<List<String>> = _orphans.asStateFlow()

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

    /** 启动时调用：清掉残留临时文件，读 registry，打开上次使用的库 */
    suspend fun initialize() = ioMutex.withLock {
        withContext(Dispatchers.IO) {
            if (initialized) return@withContext
            initialized = true
            // 导入中途被系统杀掉会留下 tmp_*.db；下载中断会留下 cacheDir/remote-import，
            // 两处都只增不减，启动时扫一遍删掉。
            cleanupStaleFiles()
            val registry = readRegistry()
            _entries.value = registry.entries
            _currentId.value = registry.currentId
            refreshOrphans()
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

    /** 切换当前库：先关旧连接，再开新连接，然后广播；新库打不开就退回原来的库 */
    suspend fun switchTo(id: String): Result<Unit> = ioMutex.withLock {
        withContext(Dispatchers.IO) {
            val entry = _entries.value.firstOrNull { it.id == id }
                ?: return@withContext Result.failure(IllegalStateException("该数据库已不存在"))
            if (_handle.value?.entry?.id == id) return@withContext Result.success(Unit)
            _busy.value = true
            val previous = _handle.value
            try {
                // 切换后所有页面回到干净状态：先关闭现有句柄并清空
                _handle.value?.closeQuietly()
                _handle.value = null
                val result = openEntryLocked(entry)
                if (result.isSuccess) {
                    _currentId.value = entry.id
                    writeRegistry()
                    bump()
                } else {
                    // 新库打不开时不能停在「没有数据库」：把刚才那个库重新打开，
                    // 只把错误文案留给 Snackbar。
                    val reason = _lastError.value
                    val fallback = previous?.entry
                    if (fallback != null && openEntryLocked(fallback).isSuccess) {
                        _lastError.value = reason ?: "切换失败，仍停留在原来的库"
                        bump()
                    } else {
                        _currentId.value = null
                    }
                }
                result
            } finally {
                _busy.value = false
            }
        }
    }

    private fun cleanupStaleFiles() {
        runCatching {
            // 导入时的临时文件叫 tmp_<毫秒>.db，SQLite 还会在旁边留下 -journal / -wal / -shm，
            // 一起清掉，别只按 .db 后缀匹配
            dir.listFiles { f -> f.name.startsWith("tmp_") }?.forEach { it.delete() }
        }
        runCatching {
            File(appContext.cacheDir, "remote-import").listFiles()?.forEach { it.delete() }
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

    /**
     * 用新文件覆盖某个已有的库（同名「重新导出」后导入时用）。
     *
     * id 和文件名保持不变，所以 registry 里的「当前库」不会失效；如果覆盖的正是
     * 正在使用的库，必须先关掉句柄再换文件 —— 连接还开着时替换底层文件，
     * SQLite 会读到旧页缓存，表现为「导入了新库但文章还是旧的」。
     *
     * 顺序上先把源文件复制成同目录下的 `.new`，再动旧文件：复制阶段失败时旧库完好，
     * 不会出现「旧的删了、新的没落成」的半截状态。
     */
    suspend fun replaceFile(id: String, source: File, articleCount: Int, userVersion: Int): Result<DbEntry> =
        ioMutex.withLock {
            withContext(Dispatchers.IO) {
                val entry = _entries.value.firstOrNull { it.id == id }
                    ?: return@withContext Result.failure(IllegalStateException("该数据库已不存在"))
                val target = File(dir, entry.fileName)
                val staged = File(dir, entry.fileName + ".new")
                val wasCurrent = _currentId.value == id || _handle.value?.entry?.id == id
                try {
                    source.copyTo(staged, overwrite = true)
                    source.delete()

                    if (wasCurrent) {
                        _handle.value?.closeQuietly()
                        _handle.value = null
                    }
                    // 伴生文件先删：留着旧的 -journal / -wal，SQLite 打开新文件时会拿旧日志回滚，
                    // 那才是真的把库写坏
                    listOf("-journal", "-wal", "-shm").forEach { suffix ->
                        runCatching { File(target.path + suffix).delete() }
                    }
                    // 同目录 rename 在 Linux 上是原子覆盖，比「先删旧文件再改名」少一个
                    // 旧库已删、新库未落成的窗口；不支持覆盖的文件系统再退回删 + 改名
                    if (!staged.renameTo(target)) {
                        if (target.exists() && !target.delete()) {
                            throw java.io.IOException("无法替换数据库文件")
                        }
                        if (!staged.renameTo(target)) throw java.io.IOException("无法写入数据库文件")
                    }

                    val updated = entry.copy(
                        sizeBytes = target.length(),
                        articleCount = articleCount,
                        importedAt = TimeText.nowIso(),
                        userVersion = userVersion
                    )
                    _entries.value = _entries.value.map { if (it.id == id) updated else it }
                    writeRegistry()
                    if (wasCurrent) openEntryLocked(updated)
                    bump()
                    Result.success(updated)
                } catch (e: Exception) {
                    Log.w(TAG, "replace failed: ${entry.fileName}", e)
                    runCatching { staged.delete() }
                    if (wasCurrent) openEntryLocked(entry)
                    Result.failure(e)
                }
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

    // ------------------------------------------------------------ 孤儿文件恢复

    /** 磁盘上有、registry 里没有的 .db（排除正在复制的 tmp_ 文件） */
    private fun orphanFiles(): List<File> {
        val known = _entries.value.map { it.fileName }.toSet()
        return runCatching {
            dir.listFiles { f -> f.isFile && f.name.endsWith(".db") && !f.name.startsWith("tmp_") }
                ?.filter { it.name !in known }
                ?.sortedBy { it.name }
                .orEmpty()
        }.getOrDefault(emptyList())
    }

    private fun refreshOrphans() {
        _orphans.value = orphanFiles().map { it.name }
    }

    /**
     * 把未登记的文件重新收编进 registry。
     * registry.json 损坏或被手工清掉时，用户的库文件其实都还在，不该只能靠卸载重装。
     */
    suspend fun recoverOrphans(): Result<Int> = ioMutex.withLock {
        withContext(Dispatchers.IO) {
            var recovered = 0
            orphanFiles().forEach { file ->
                val entry = recoverEntry(file) ?: return@forEach
                _entries.value = _entries.value + entry
                recovered++
            }
            if (recovered > 0) {
                // 之前一个库都没有（registry 丢了）时，把恢复出来的第一个直接打开，
                // 免得列表里显示「使用中」而文章页还是空的
                if (_handle.value == null) {
                    _entries.value.firstOrNull()?.let { openEntryLocked(it) }
                }
                writeRegistry()
            } else {
                refreshOrphans()
            }
            Result.success(recovered)
        }
    }

    /** 能通过导入时的同一套校验（文件头 / quick_check / article 表与列）才收编 */
    private fun recoverEntry(file: File): DbEntry? {
        val info = ImportService.inspect(file) ?: return null
        return DbEntry(
            id = newId(),
            displayName = "恢复的库 · " + TimeText.absolute(TimeText.nowIso()).drop(5),
            fileName = file.name,
            sizeBytes = file.length(),
            articleCount = info.articleCount,
            importedAt = TimeText.nowIso(),
            userVersion = info.userVersion
        )
    }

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
            FileOutputStream(tmp).use { out ->
                out.write(root.toString(2).toByteArray(Charsets.UTF_8))
                out.flush()
                out.fd.sync()
            }
            // 同目录 rename 在 Linux 上是原子的，可以直接覆盖。
            // 原来是「先删旧文件再改名」，中间崩一次 registry.json 就没了 ——
            // 所有已导入的库会从列表里消失（文件还在，成了孤儿）。
            if (!tmp.renameTo(registryFile)) {
                // 少数文件系统不支持重命名覆盖，退回「删 + 改名」，并尽力保证不留空窗
                if (registryFile.exists() && !registryFile.delete()) {
                    throw java.io.IOException("无法替换 registry.json")
                }
                if (!tmp.renameTo(registryFile)) throw java.io.IOException("registry.json 写入失败")
            }
        }.onFailure { Log.e(TAG, "写入 registry 失败", it) }
        refreshOrphans()
    }

    fun newId(): String = UUID.randomUUID().toString()

    private data class Registry(val currentId: String?, val entries: List<DbEntry>)
}
