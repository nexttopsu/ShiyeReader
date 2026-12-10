# 拾页（ShiyeReader）

把网页采集平台积累的文章库装进口袋，随时翻阅。

纯本地离线阅读器：不联网、无账号、无后端。数据来自你自己导入的 SQLite 文件（唯一会发请求的两处：封面图走 Coil，扫码导入时从你自己起的局域网服务下载 `.db`）。

- applicationId / namespace：`com.shiye.reader`
- minSdk 34（Android 14）· targetSdk 37 · 版本 1.0.0
- Kotlin 2.2 · Jetpack Compose + Material 3（固定靛蓝 + 冷调白，不跟随壁纸取色）· 单 Activity + Navigation Compose · MVVM
- 数据库：手写 `SQLiteDatabase` + `rawQuery` + Cursor 手动映射，**不使用 Room**

---

## 构建

```bash
export JAVA_HOME=<JDK 21>
./gradlew :app:assembleDebug          # 产物 app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:lintDebug              # 静态检查

# 发布包（需要签名，见下节）
./gradlew :app:assembleRelease        # 产物 app/build/outputs/apk/release/app-release.apk
```

### 发布签名

签名信息不写进版本库：密钥库放在 `keystore/`、口令放在 `keystore.properties`，两者都在 `.gitignore` 里。构建脚本按 **`keystore.properties` → Gradle 参数 `-PstorePassword/-PkeyPassword` → 环境变量 `SHIYE_STORE_PASSWORD`/`SHIYE_KEY_PASSWORD`** 的顺序取口令，缺任意一个就跳过签名（出 unsigned 包，装不上），不会把异常埋在日志里。

```properties
# keystore.properties（照 keystore.properties.example 填）
storeFile=keystore/shiye-release.jks
storePassword=******
keyAlias=com.shiye.reader
keyPassword=******
```

CI 或不方便落盘口令时：`./gradlew :app:assembleRelease -PstorePassword=*** -PkeyPassword=***`。

签名方案开了 **v2 + v3、关掉 v1**（`minSdk` 34，v1 服务的是 Android 6 及更早，用不上；v3 留着是为了以后还能做密钥轮换）。实测 AGP 9 在 v3 打开时写出的包只带 v3 块（`apksigner verify` 报 v2 = false、v3 = true），对 API 34+ 设备完全够用，`adb install` 验证通过。

`keystore/shiye-release.jks` 一旦用于对外发布就不能更换：换了签名等于换了应用身份，老用户只能卸载重装，本地数据库也会一起丢——**务必离线另备一份**，别只放在这台机器上。证书信息：`CN=yourcomname, OU=IT, O=yourcomname, C=CN`，SHA-256 `78:3E:2A:D4:…:60:1D`，有效期到 2126-11-08。

当前发布包未开 R8（`optimization { enable = false }`），装出来约 30MB。要压体积再把 `optimization.enable` 打开并补 keep 规则，届时需要重新回归相机扫码与 SQLite 两条路径。

版本号不用手工维护：`app/build.gradle.kts` 里 `versionCode` 取「距 1970 的分钟数」、`versionName` 取构建时刻（如 `1.0.261201.134615`），每次打包自动变化。为此 `gradle.properties` 里 **关掉了 configuration cache** —— 它会把配置阶段读到的系统时间一并缓存，导致版本号不变、任务全部 UP-TO-DATE，连 APK 都不重新生成。


工程使用 AGP 9.3.2（built-in Kotlin）与 Compose BOM 2026.02.01，依赖仅 androidx 官方库 + Coil 2.7 + CameraX 1.4.2 + ZXing core 3.5.3（扫码解码，纯 Java 无 UI）。

## 使用

1. 首次启动进入空态，点「去导入数据库」。
2. 选择采集平台导出的 `.db`（或 `.sqlite/.sqlite3/.db3`）。导入前会做三重校验：SQLite 文件头、`PRAGMA quick_check(1)`、`sqlite_master` 里必须有 `article` 表。
3. 导入后自动成为当前库；已有当前库时会用 Snackbar 询问「是否切换」。
4. 也可以在系统文件管理器里对 `.db` 文件选择「打开方式 → 拾页」，走同一套导入流程。
5. **同名库**：判定是「文件名（去掉扩展名）+ 文件大小」。同名同大小当作已经导入过，只问要不要切过去；同名但大小不同说明是重新导出过的版本，会弹窗问一次 ——
   **替换旧库**（覆盖文件，库里原有收藏一并消失，库的位置和「使用中」状态不变）或 **保留两个**（另存为「原名（新）」，两个都能点开），点弹窗外面则取消这次导入、什么都不改。
6. **扫码导入**：数据库页右上角 `+` →「扫码导入」，扫电脑屏幕上生成的二维码，应用会直接下载并导入（大库不用再倒文件）。
   首次下载时如果系统弹出「附近的设备」权限，请选允许 —— Android 17 起访问局域网需要这个权限，拒绝的话连接会被系统掐断、只表现为超时。
7. 首页右上角齿轮**点一下直接打开设置弹窗**（不再弹「更多」菜单再选一次）；设置里只放主题，正文字号统一在文章详情页右上角的字号按钮里调（小 / 中 / 大 / 特大 四档，15 / 17 / 20 / 24sp），两处不重复。切数据库仍走底部导航或空态按钮。
8. **书架**：底部导航中间是「书架」，页内有「收藏 / 最近阅读」两个分段，卡片样式和文章列表同一套、不带筛选。文章详情页底部第一个按钮是「收藏 / 取消收藏」。
   **收藏**：列出当前库里所有收藏过的文章，按收藏时间倒序。收藏记在**当前数据库文件里**，换库就是另一套收藏，库文件导出/重导时收藏跟着一起走。
   **批量收藏**：列表里长按任意一篇进入多选，顶部条中间的收藏按钮把所选一次收进去 —— 已收藏的会被跳过（不会刷新收藏时间、打乱收藏列表的顺序），提示条上写明「已收藏 N 篇，M 篇原来就在」，并可以撤销本次新增的那些。
   **最近阅读**：打开详情页即记一条，最多留 50 条、最新的在最上面，标题右侧「清除」一键清空；删除文章时同步从里面剔除。只记「打开过」，和「读到哪儿」是两套数据 —— 主动滑回页首会清掉位置记录，但不该让这篇从最近阅读里消失。
   **读到 X%**：卡片元信息行末尾会显示「· 读到 20%」，按正文条目数折算（不含首尾哨兵项），没进正文的篇目不显示。
9. **接着上次读**：文章读到一半直接返回、或者应用被划掉，下次打开这篇会直接落在上次那一屏（滚动停稳约 0.4 秒记一次，退出页面时再补记一次）。换过解析方式、或文章被重新采集导致分段数变了，会按读过的比例落在附近，不会回到页首；主动滑回开头再退出则不记位置，下次仍从顶部开始。

> 要导入的库需要哪些表、哪些字段、值怎么写：见 [数据库导入说明.md](数据库导入说明.md)。

测试数据：

```bash
python tools/make_sample_db.py --out sample/sample-large.db --articles 120
python tools/make_sample_db.py --out sample/sample-small.db --articles 40 --seed 21
adb push sample/sample-large.db /sdcard/Download/
```

扫码导入需要一个局域网内的下载服务，仓库里带了一个不用装依赖的单文件服务：

```bash
python tools/serve_db.py sample/sample-large.db
```

脚本会打印本机局域网 IP 拼出的下载地址，装了 `qrcode` 就在终端里直接画二维码（`pip install qrcode` 可选）；手机和电脑连同一个 Wi-Fi，扫屏幕即可。也可以从「数据库 → 右上角 + → 输入下载链接」手输该地址，或用系统相机扫码后用「打开方式 → 拾页」打开。

## 目录结构

```
app/src/main/java/com/shiye/reader/
├── MainActivity.kt            # 单 Activity、edge-to-edge、文件关联 intent 入口
├── ShiyeReaderApp.kt          # NavHost + 底部导航 + 全局 Snackbar 事件
├── data/
│   ├── Models.kt              # 列表/详情模型、筛选条件、时间格式工具
│   ├── AppDatabase.kt         # 当前库句柄 MutableStateFlow + registry.json
│   ├── ArticleDao.kt          # 全部 SQL（keyset 分页、LIKE 转义、删除/撤销）
│   ├── ImportService.kt       # 复制 → 校验 → 落盘 → 登记
│   ├── RemoteImportService.kt # 扫码/链接下载：URL 归一化、断流重试、进度、SQLite 头校验
│   ├── LibraryRepository.kt   # Dispatchers.IO + 错误文案 + 撤销数据
│   ├── Prefs.kt               # 字号、主题、搜索历史、上次 tab、读到哪儿、最近阅读
│   └── AppMessages.kt         # 跨页面提示事件
└── ui/
    ├── articles/              # 列表、搜索、筛选、详情
    ├── favorites/             # 书架：收藏 + 最近阅读两个分段
    ├── database/              # 数据库管理（添加/切换/删除/下载进度）
    ├── scan/                  # 扫码页：CameraX 预览 + ZXing 解码
    ├── settings/              # 设置 BottomSheet
    ├── common/                # 骨架屏、空态、错误态、高亮、细滚动条
    └── theme/                 # Material 3 主题与阅读样式

tools/
├── make_sample_db.py          # 造测试库
├── make_icon.py               # 从 ic_launcher-source.png 生成图标素材
└── serve_db.py                # 局域网下载服务（扫码导入用）
```

## 几个关键实现决定

- **Keyset 分页**：`WHERE (排序值 < ? OR (排序值 = ? AND id < ?)) ORDER BY 排序值 DESC, id DESC LIMIT 31`，深页不会退化；同时取 31 条判断 `hasMore`。
- **列表绝不 `SELECT *`**：`content` + `rawHtml` 占库体积 95%，列表只取 10 个字段，摘要用 `substr(COALESCE(NULLIF(summary,''), content, ''), 1, 200)` 在 SQL 层截断，避免把 24 KB 正文读进内存。
- **LEFT JOIN**：`site`/`category` 可能被删而 `article.siteId` 仍指向旧 id，关联取不到名字时显示「未知来源」，绝不丢行。
- **搜索只搜标题**：`a.title LIKE ? ESCAPE '\'`，用户输入里的 `% _ \` 自行转义；防抖 300 ms。原来连 `summary` + `content` 一起 LIKE，正文是几十 KB 的 TEXT，每敲一个字就是一次全表扫，数据量一大就肉眼可见地卡；而正文命中在列表里也看不出为什么命中（snippet 取的是 summary）。现在输入框的提示语是「搜索标题」。
- **打开方式**：外部库可能是 WAL 头，用 `openDatabase(..., OPEN_READWRITE)`（只读模式无法创建 `-shm` 会直接报错），首次打开顺手 `PRAGMA journal_mode=DELETE`。
- **导入时校验到列**：文件头 + `PRAGMA quick_check(1)` + `article` 表存在，这三道之外再看 `PRAGMA table_info(article)`。读取路径真正用到的 14 个列缺一个就直接拒绝，文案点名缺了哪几列 —— 否则表现是列表打不开或删除时抛 `no such column`。`updatedAt` / `taskId` 只有撤销回写会用到，属于可选列：缺了就按实际存在的列降级（`ArticleDao.existingColumns()`），读整行和回写都用同一份列名，`PendingUndo` 里带着这份列表。
- **删除/撤销**：删除前把整行（含 `content`、`rawHtml`）读进内存；撤销按原 id `INSERT OR REPLACE` 回写。撤销数据只保留一次操作，Snackbar 消失即丢弃。详情页删除只由 `onRemoved` 返回上一页一处 pop —— 之前 `deleted` 状态还挂着一个 `LaunchedEffect` 再 pop 一次，转场动画里第二次 pop 会把列表页一起退掉。
- **切换库失败要回滚**：`AppDatabase` 单例持有 `MutableStateFlow<DbHandle>`，关旧连接→开新连接→广播，所有页面订阅刷新，不重启进程。新库打不开（文件被占用、损坏）时会把原来那个库重新打开，只把失败原因留在 Snackbar 里；否则界面会停在「还没有数据库」，只能再切一次或重启。
- **同名库不静默并存**：重复判定是「文件名 + 字节数」。同名同大小 = 同一个文件，只提示「已导入过」；同名不同大小 = 重新导出的版本，`ImportService` 把校验通过的新文件先留在 `tmp_*.db`，弹窗问过再落库 —— 选「替换旧库」走 `AppDatabase.replaceFile()`：先复制成同目录 `.new`，关掉旧句柄、删掉伴生 `-journal/-wal`，再用原子 `rename` 覆盖（同目录 rename 在 Linux 上可以覆盖，不留「旧的删了新的没落成」的窗口），id 与文件名不变，所以 registry 里的「当前库」不会失效、也不需要重新打开列表；选「保留两个」另起一条 `原名（新）`；点弹窗外面则清掉暂存文件。以前只按「同名 + 同大小」判重，同名不同大小会静默多出一条一模一样的记录，用户根本分不清哪条是新的。
- **registry.json 原子写**：写 `registry.json.tmp` → `fd.sync()` → 同目录 `renameTo` 覆盖（Linux 上 rename 是原子的）。原来是「先删旧文件再改名」，中间崩一次库列表就全没了，文件还在但谁也看不到。
- **启动清理与空间预检**：导入中途被系统杀掉会在 `filesDir/db/` 留下 `tmp_*.db`，SQLite 还会在旁边留 `-journal`（只删 `.db` 的话 journal 会永远留着），启动时按 `tmp_` 前缀连伴生文件一起清，`cacheDir/remote-import/` 也一并清空。复制前用 `StatFs` 比对剩余空间（留 16 MB 余量），不够就明说「需要约 N MB，可用 M MB」，而不是让用户看到 `ENOSPC`。
- **孤儿库文件可恢复**：registry.json 丢了并不意味着库没了。数据库页会列出磁盘上未登记的 `.db`（排除 `tmp_`），给一张「发现 N 个未登记的库文件」卡片；点恢复后逐个过一遍导入时的同一套校验，通过就重新登记，若当前一个库都没有会直接把恢复出来的第一个打开。
- **正文 HTML 渲染**：自己写的最小渲染器（`ui/html/HtmlBody.kt`），不引第三方库。只覆盖阅读场景的标签：`p / br / h1-h6 / ul / ol / li / blockquote / pre / code / strong / b / em / i / u / s / a / img / hr / figure`。解析顺序是 `content`（本身是 HTML 时）→ `rawHtml`（content 是纯文本时）→ 按空行分段的纯文本兜底；`script/style/head/nav/footer/aside/form/svg` 在解析前剥掉，`<article>/<main>/<body>` 里优先取最内层的正文容器。两个有意为之的取舍：段落文本里的空行照样拆段（真实数据大量是「纯文本塞进 `<p>`」，严格按 HTML 折叠会让整篇只剩一段）；首个与标题重复的一级标题会被去掉，避免和顶部 AppBar 打架。正文里的 `<a>` 与配图点击都经 `LocalUriHandler` 走和「原文」按钮一致的 Custom Tabs。解析器与分段规则有 21 个 JVM 单测（`HtmlTest.kt` + `HtmlParagraphTest.kt`），不需要模拟器。解析放在 `produceState` + `Dispatchers.Default` 里跑，不在组合期同步执行 —— `rawHtml` 抓的可能是整页 HTML，主线程解析长页面时首帧必然掉帧；解析结果没回来之前正文区先留白，也不会闪一下纯文本兜底。段落切分的 `Regex` 提到文件级常量，避免每次取 `paragraphs` 重新编译。段间距不写死 dp：`ui/theme/Theme.kt` 的 `readingGap()` 把当前字号换算成 1em（默认 17sp≈17dp），段落、标题、列表、引用、代码块、配图、分隔线的间距都从它派生 —— 原来固定 12dp，只相当于 0.4 行、段落几乎连成一片，而且切到大号字时不会跟着放大。
- **段落切分规则**：真实采集数据有三种形态 —— 空行分段、一行一段、按宽度硬折行。只按空行切时，后两种会整篇并成一段、段间距消失（真机上表现为「段落之间没有间距」）；一律按换行切又会把硬折行的一句话劈成两段。所以统一走 `data/Models.kt` 的 `splitParagraphs()`：先按空行切（`\n` 之间允许夹 NBSP / 全角空格，采集器常用 `&nbsp;` 撑空行），切不出多段再按行切，但只有「多数行以句末标点收尾」（`isParagraphLike()`）才认作一段一行。HTML 分支同理：`<br><br>` 或正文里直接写死的 `\n` 撑出来的分段，在 `HtmlBody.splitParagraphBlock()` 里用同一套判定拆成独立段落块，从而拿到和其他段落一样的 1em 间距；拆分只裁 ASCII 空白，保留中文小说用全角空格做的段首缩进。四种形态（纯文本单换行 / 纯文本空行 / `<p>` / `<br>`）现在段间距与行距的比值完全一致（模拟器实测：段间 79px、行间 40px）。
- **收藏跟着库走**：`ArticleDao` 里的 `shiye_favorite(articleId, favoritedAt)` 建在**当前库自己的文件**里——换库就换一套收藏，库文件被导出/重导也不会丢。表只在「第一次收藏」时 `CREATE TABLE IF NOT EXISTS` 出来，没收藏过的库不会被写入任何东西；读路径先查 `sqlite_master`，没有表就按零收藏处理，不会因为缺表把列表打崩。收藏列表用 `JOIN article` 查询，文章被删后收藏行自然查不出来（行本身留着，撤销恢复文章时收藏状态也跟着回来）。排序是 `favoritedAt DESC, a.id DESC` 的 keyset 分页，游标带这一页最后一条的收藏时间；重复收藏走 `INSERT OR REPLACE` 刷新时间，所以「再收一次」会回到最前面。详情页先落库再改 UI（写入失败不该假装切换成功），成功后 `AppDatabase.bump()` 让收藏页在后台自己刷新，不用手动回到 tab 下拉。
- **批量收藏不刷新已有时间**：单条收藏用 `INSERT OR REPLACE`（再收一次回到最前），批量收藏走 `ArticleDao.favoriteMany()`，先按 100 条一批查出哪些已收藏，只对剩下的做 `INSERT`，整批在一个事务里。如果直接批量 `INSERT OR REPLACE`，一次「全选 + 收藏」会把所有老收藏的 `favoritedAt` 刷成同一时刻，收藏列表的顺序被整个打乱——用户看到一堆老文章突然跑到最前，而且没有任何线索说明为什么。所以「已收藏的跳过」是刻意的语义，提示条也会把「N 篇原来就在」说出来。撤销只删这次真正新增的 id（`unfavorite`），不会误伤本来就在收藏里的。
- **读到哪儿会记住（按文章）**：位置记的是「LazyColumn 首个可见项下标 + 项内偏移 + 当时的总项数」，存在 `Prefs` 的 `reading_positions`（一个 JSON，最多 200 篇，按最近读过淘汰）。key 是「库 id#文章 id」—— 文章 id 只在各自的库文件里唯一，只用 id 的话换库之后会跳到另一篇的位置。写盘由 `TrackReadingPosition` 负责：滚动停手 400 ms 后写一次（`collectLatest` + `delay` 天然防抖，不必每帧写），页面销毁时在 `finally` 里补记一次 —— 半路按返回键时待写的那次往往正好被取消，不补就会退回上一次停手的地方。恢复刻意不走「先出列表再 `scrollToItem`」：那会实实在在画出半页页首再跳过去，长文里很明显；改成正文解析提到 `ArticleDetailScreen` 这一层（由 `produceState` + `Dispatchers.Default` 跑），等条目数确定后才用 `rememberLazyListState(initialFirstVisibleItemIndex = …)` 建列表，因此第一次布局就落在原位，中间只留骨架屏。条目总数对不上（切过解析方式、文章被重新采集）时按「读过的比例」等比换算，宁可差几段也不把人扔回页首；反过来，主动滑回开头再退出会把这个记录删掉，否则下次打开还会被送到中间。文章删除 / 批量删除时顺手清位置（`Prefs.forgetReadingPositions`）。换算规则有 7 个 JVM 单测（`ReadingPositionTest`）。
- **最近阅读不复用位置记录**：`Prefs` 里另存一张 `recent_reads`（key 是库 id → `[[文章 id, 时间]]`，上限 50），而不是从 `reading_positions` 里推。位置记录在「主动滑回页首再退出」时会被删掉，如果拿它当最近阅读的数据源，一篇明明读过的文章会凭空从列表里消失。同时 `Prefs` 的变更不会 bump `AppDatabase.revision`（那会让列表整体重查），靠单独的 `recentRevision: StateFlow` 通知书架刷新。查询走 `ArticleDao.byIds`（100 条一批 `IN`）后**在内存里按传入顺序重排** —— `IN` 不保证返回顺序，而这里的顺序就是「谁先打开」。插入规则抽成纯函数 `addRecent(list, id, at, max)`，方便单测。
- **滚动条只做指示不接拖动**：`ui/common/Scrollbar.kt` 的 `FadingScrollbar` 用 `snapshotFlow { isScrollInProgress }` + `collectLatest` 控制淡入淡出（滑动 180ms 淡入，停手 800ms 后淡出，期间再次滑动会取消隐藏）。位置按 `first.index + first.offset/first.size` 到 `last.index + 1` 归一，滑块最小 40dp；`end - start >= total`（一屏装得下）时整条不画，避免短列表出现一根满格长条。没有做拖动的原因是详情页已有长按选词、划句这类手势，叠一层拖动滑块容易抢事件；列表页则已经有 swipe 删除和多选。
- **列表不显示采集状态**：状态圆点只在详情页顶部 chip 里看得到。列表卡片元信息收敛成「站点 · 栏目 · 时间（· 读到 X%）」后，一屏能多放一两行；`ArticleFilter.statuses` 连同 `ArticleDao.buildWhere` 里的 `detailStatus IN (…)` 一并删掉了，「全部状态」这个筛选项点了等于没点，留着只是噪音。没有库时整行筛选和两个下拉都不渲染。
- **详情页悬浮操作条**：`ArticleDetailScreen` 里用 `snapshotFlow` 盯 `ScrollState`，按 **dp 累计**判断方向而不是按单帧像素——原来阈值是 4px（约 1.3dp），手指轻微抖动、惯性滚动末尾点停的回弹都能把条子弹出来，长文里尤其容易误触。现在是同方向位移累加、反向清零：往回滑累计够 40dp（约一行正文）才浮现，继续向下读累计 28dp 才收起，首尾常驻。另外 `maxValue` 变化时（切字号、正文图片加载完导致重排）会重置基准并清空累计，避免把「内容变高导致 scrollValue 被夹取」误判成用户回滑。
- **扫码导入**：入口挂在数据库页右上角 `+`（BottomSheet 三项：从文件选择 / 扫码导入 / 输入下载链接），不另占首页空间。扫码用 CameraX `LifecycleCameraController` + `PreviewView`，`ImageAnalysis` 取 `STRATEGY_KEEP_ONLY_LATEST`，直接把 YUV 的 Y 平面当灰度图交给 ZXing 的 `PlanarYUVLuminanceSource`，只允许 `QR_CODE`，不经过 Bitmap 转换。下载走 `HttpURLConnection` 流式写盘（不整包进内存），1 GB 上限；`contentLength` 与实际写入字节数对不上就当作断流抛错重进重试（最多 3 次，指数退避），404/非 SQLite 这类业务错误不重试。落到 `cacheDir` 后复用 `ImportService` 的三重校验再入库，最后删临时文件。中文输入法容易把 URL 打成全角，`normalize()` 会先做全角折半角。下载中数据库页显示进度卡片（已下载 / 总量 / 取消），下载结束会自动导入并询问是否切换。
- **局域网权限**：`targetSdk = 37`，而 Android 17 起「本地网络访问」对 targetSdk ≥ 37 的应用默认阻断，访问 `192.168.x.x` 这类内网地址要 `ACCESS_LOCAL_NETWORK` 运行时权限（属于「附近的设备」权限组）。不声明的话 `HttpURLConnection` 会被网络栈直接掐断，表现为超时、无异常、无弹窗，而浏览器因为自己适配过所以能正常下载。`data/LocalNetworkAccess.kt` 负责判断（只在 `SDK_INT >= 37` 时需要），扫码和手动输链接的入口统一在 `ShiyeReaderApp` 里过这道闸，`RemoteImportService.download()` 再兜一层，避免用户点了没反应。
- **备份只带走偏好设置**：`res/xml/data_extraction_rules.xml` 把 `filesDir/db/` 整个排除在 Auto Backup / 设备迁移之外。库动辄几十上百 MB，远超单应用 25 MB 配额，真备份会静默失败；更糟的是 registry 和 `.db` 文件是分开的，部分恢复后会出现「有条目没文件」，点进去就报「数据库文件已丢失」。恢复后库需要重新导入，但状态是干净的。
- **配色固定不跟随壁纸**：`ui/theme/Theme.kt` 里给死了一套靛蓝色板（primary `#4E5E8B`、primaryContainer `#AFC0F4`、surface `#FAF8FE`、surfaceContainer `#EEEDF6`），不调 `dynamicLightColorScheme`。跟着 Material You 走的话同一份 APK 在壁纸偏暖的机器上会变成豆沙红，和设计稿完全两回事。
- **图标**：源文件是根目录的 `ic_launcher-source.png`（米白卡片 + 绿纸 + 珊瑚折角 + 45° 长投影），`tools/make_icon.py` 负责把它拆成自适应图标的两层。抠图不能按「离底色多远」算——卡片自带很淡的渐变和长投影，拿边缘取色当背景会把内圈亮部一起抠出来，变成一个方框；改成按 HSV 分离：饱和的算前景、中性且偏亮的算背景、投影用「强饱和像素当种子往邻域生长」做门槛，避免边缘长出孤立的杂点。长投影单独丢掉，因为它只适合原图那种卡片构图，进了圆形遮罩会被切成一条毛边斜带。抠完按 alpha 外接框重新居中，实心部分占 108 视口里的 50 个单位，四角到圆心 35.4 < 安全圆半径 36，圆形/方圆形/圆角矩形任何遮罩都不切边。启动画面（`values-v31`）单独引一份 `ic_splash_logo`，夜间是提亮版——如果直接用 `drawable-night` 覆盖前景层，桌面图标也会一起被改掉。`monochrome` 由同一份 alpha 剪影生成，供 Android 13+ 主题图标用。

## 验收自测（Pixel 模拟器，API 35 / 36 均走过）

- 空环境启动 → 空态 → 导入 `sample-large.db`（120 篇）→ 列表正常
- 搜索只命中标题：搜 `JOIN`（只出现在正文里）→ 共 0 篇；搜 `Compose` → 2 篇且标题高亮
- 站点（机核）+ 时间区间组合筛选 → 3 篇；排序切换为「文章时间」降序生效；「清除筛选」回到全部
- 详情页底部第一个按钮是「收藏 / 取消收藏」（原来的「原文」按钮撤掉，正文里的链接仍走 Custom Tabs），收藏后按钮变浅色「取消收藏」
- 书架 · 收藏：空态提示「还没有收藏」→ 收藏两篇 → 按收藏时间倒序、最近的在前；从收藏进详情取消收藏 → 返回后列表即时少一条、计数同步
- 收藏跟库绑定：切到另一个库收藏为空，切回原库收藏仍在；收藏的文章被删后可撤销恢复，且仍在收藏里
- 批量收藏：长按进入多选 → 选 4 篇（其中 1 篇已收藏）→ 顶部收藏按钮 → 提示条「已收藏 3 篇，1 篇原来就在」→ 收藏分段里多了 3 篇且排在原来的前面、那 1 篇位置没变 → 点「撤销」→ 回到 3 篇（原有那篇还在）
- 批量收藏全选已收藏的文章 → 提示条「所选 N 篇都已在收藏中」且没有「撤销」按钮；选 0 篇时收藏/删除按钮均为禁用态
- 书架 · 最近阅读：打开三篇后返回 → 分段角标列表最新在前、无重复；点「清除」→ 变空态；再打开同一篇一次只占一条
- 书架 · 最近阅读封顶：连续打开 60 篇 → 只留最近 50 条，最早的两篇被淘汰
- 读到 X%：文章读到约 20% 退出 → 列表与书架卡片末尾显示「· 读到 20%」；没进正文就返回的篇目不显示
- 列表不显示采集状态：文章页 / 搜索 / 收藏 / 最近阅读四处卡片元信息只有「站点 · 栏目 · 时间」，状态只在详情页顶部 chip
- 空库启动 → 筛选行和两个下拉都不出现，只有空态
- 细滚动条：长列表滑动时右侧出现 3dp 灰条，停手约 1 秒后淡出；一屏装得下的列表（空态、两三条）不出现
- 详情页正文按空行分段、字号可调、原文走 Custom Tabs、复制链接、删除二次确认
- 详情页删除后只回到列表一层（不会连列表一起退掉），计数 -1、Snackbar「已删除」+「撤销」，撤销后计数与文章都回来
- 导入一个删掉 `summary` 列的库 → 提示「这个库的结构和当前版本不匹配（缺少 summary 列），请用最新版采集平台重新导出」，且库目录里不留 `tmp_*` / `-journal` 残留
- 手工删掉 `registry.json` 后重启 → 数据库页出现「发现 1 个未登记的库文件」→ 恢复后库可用并自动成为当前库，文章列表直接出内容
- 手工注入一个文件名不存在的库条目 → 点「切换到该库」失败后仍停留在原库，文章列表照常可用（不会变成「还没有数据库」）
- 预置 `files/db/tmp_*.db` 与 `cacheDir/remote-import/*` → 冷启动后被清空
- 详情页悬浮操作条：向下阅读收起、往回滑够 40dp 才浮现、首尾常驻；小幅抖动/回弹/切字号不误触发
- 正文段间距按 1em 跟随字号（小 15 / 中 17 / 大 20 / 特大 24sp 四档疏密一致），段落之间不再是「贴着」的观感
- 四种正文形态段间距一致：纯文本单换行、纯文本空行、`<p>`、`<br>`（模拟器实测段间 79px / 行间 40px）；中文小说按段拆开后段首全角缩进仍在，硬折行的正文不会被劈成两段
- 单条/批量删除后 Snackbar「已删除 N 篇」+「撤销」→ 撤销后文章回到原位、计数恢复
- 导入第二个库 → Snackbar 询问切换 → 切换后文章数 120→40
- 同名库：同名同大小再导 → 只提示「已经导入过了」；同名不同大小 → 弹窗列出两边的「体积 · 篇数」→
  选「替换旧库」后库里仍是 1 条、体积与篇数换成新的、「使用中」不变、文章列表即时变成新库的篇数；
  选「保留两个」→ 出现「原名（新）」第二条；点弹窗外面 → 库列表不变（下次导入同一文件仍会正常弹窗，说明暂存文件已清掉）
- 删除当前库被拦截并提示；删除其他库成功并删除文件
- `.db` 文件关联已注册（`cmd package query-activities` 可查到 MainActivity）
- 数据库页 `+` → BottomSheet 三项正常；扫码页首次进入走权限引导 → 授权后相机预览 + 四角取景框正常
- `python tools/serve_db.py` 起服务，应用内「输入下载链接」下载 0.3 MB / 7.2 MB / 26 MB 三个库全部成功入库，进度卡片实时刷新，列表显示 `26.0 MB · 40 篇`
- 不合法链接（非 http、404、非 SQLite 文件）各有明确文案，不会污染库目录
- 单测覆盖：`HtmlTest`(15) + `HtmlParagraphTest`(6) + `ParagraphSplitTest`(7) + `DaoLogicTest`(11) + `RemoteImportTest`(9) + `RemoteDownloadTest`(5) + `QrDecoderTest`(4)，共 57 例全通过；`lintDebug` 0 error（27 条 warning 全是 AGP / 依赖版本 / UseKtx 提示）
- 图标：桌面抽屉、应用信息页（系统圆形遮罩）、日间/夜间启动画面四处都已核对，图案居中无切边；`monochrome` 剪影可辨

已知环境限制：Android 模拟器的 `10.0.2.2` 重定向通道下传 7 MB 以上文件会中途断流（服务端日志是 200 完成），真机 Wi-Fi 或 `adb reverse` 走 `127.0.0.1` 均正常；应用侧已加自动重试兜底。模拟器虚拟摄像头拍不到真实二维码，扫码解码由 `QrDecoderTest` 用 ZXing 编码二维码反向喂 YUV 验证。
