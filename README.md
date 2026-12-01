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
```

版本号不用手工维护：`app/build.gradle.kts` 里 `versionCode` 取「距 1970 的分钟数」、`versionName` 取构建时刻（如 `1.0.261201.134615`），每次打包自动变化。为此 `gradle.properties` 里 **关掉了 configuration cache** —— 它会把配置阶段读到的系统时间一并缓存，导致版本号不变、任务全部 UP-TO-DATE，连 APK 都不重新生成。

工程使用 AGP 9.3.2（built-in Kotlin）与 Compose BOM 2026.02.01，依赖仅 androidx 官方库 + Coil 2.7 + CameraX 1.4.2 + ZXing core 3.5.3（扫码解码，纯 Java 无 UI）。

## 使用

1. 首次启动进入空态，点「去导入数据库」。
2. 选择采集平台导出的 `.db`（或 `.sqlite/.sqlite3/.db3`）。导入前会做三重校验：SQLite 文件头、`PRAGMA quick_check(1)`、`sqlite_master` 里必须有 `article` 表。
3. 导入后自动成为当前库；已有当前库时会用 Snackbar 询问「是否切换」。
4. 也可以在系统文件管理器里对 `.db` 文件选择「打开方式 → 拾页」，走同一套导入流程。
5. **扫码导入**：数据库页右上角 `+` →「扫码导入」，扫电脑屏幕上生成的二维码，应用会直接下载并导入（大库不用再倒文件）。
   首次下载时如果系统弹出「附近的设备」权限，请选允许 —— Android 17 起访问局域网需要这个权限，拒绝的话连接会被系统掐断、只表现为超时。
6. 首页右上角齿轮**点一下直接打开设置弹窗**（不再弹「更多」菜单再选一次）；设置里只放主题，正文字号统一在文章详情页右上角的字号按钮里调，两处不重复。切数据库仍走底部导航或空态按钮。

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
│   ├── Prefs.kt               # 字号、主题、搜索历史、上次 tab
│   └── AppMessages.kt         # 跨页面提示事件
└── ui/
    ├── articles/              # 列表、搜索、筛选、详情
    ├── database/              # 数据库管理（添加/切换/删除/下载进度）
    ├── scan/                  # 扫码页：CameraX 预览 + ZXing 解码
    ├── settings/              # 设置 BottomSheet
    ├── common/                # 骨架屏、空态、错误态、高亮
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
- **搜索**：`title/summary/content LIKE ? ESCAPE '\'`，用户输入里的 `% _ \` 自行转义；防抖 300 ms。
- **打开方式**：外部库可能是 WAL 头，用 `openDatabase(..., OPEN_READWRITE)`（只读模式无法创建 `-shm` 会直接报错），首次打开顺手 `PRAGMA journal_mode=DELETE`。
- **删除/撤销**：删除前把整行（含 `content`、`rawHtml`）读进内存；撤销按原 id `INSERT OR REPLACE` 回写。撤销数据只保留一次操作，Snackbar 消失即丢弃。
- **切换库**：`AppDatabase` 单例持有 `MutableStateFlow<DbHandle>`，关旧连接→开新连接→广播，所有页面订阅刷新，不重启进程。
- **正文 HTML 渲染**：自己写的最小渲染器（`ui/html/HtmlBody.kt`），不引第三方库。只覆盖阅读场景的标签：`p / br / h1-h6 / ul / ol / li / blockquote / pre / code / strong / b / em / i / u / s / a / img / hr / figure`。解析顺序是 `content`（本身是 HTML 时）→ `rawHtml`（content 是纯文本时）→ 按空行分段的纯文本兜底；`script/style/head/nav/footer/aside/form/svg` 在解析前剥掉，`<article>/<main>/<body>` 里优先取最内层的正文容器。两个有意为之的取舍：段落文本里的空行照样拆段（真实数据大量是「纯文本塞进 `<p>`」，严格按 HTML 折叠会让整篇只剩一段）；首个与标题重复的一级标题会被去掉，避免和顶部 AppBar 打架。正文里的 `<a>` 与配图点击都经 `LocalUriHandler` 走和「原文」按钮一致的 Custom Tabs。解析器有 15 个 JVM 单测（`app/src/test/.../HtmlTest.kt`），不需要模拟器。段间距不写死 dp：`ui/theme/Theme.kt` 的 `readingGap()` 把当前字号换算成 1em（默认 17sp≈17dp），段落、标题、列表、引用、代码块、配图、分隔线的间距都从它派生 —— 原来固定 12dp，只相当于 0.4 行、段落几乎连成一片，而且切到大号字时不会跟着放大。
- **详情页悬浮操作条**：`ArticleDetailScreen` 里用 `snapshotFlow` 盯 `ScrollState`，按 **dp 累计**判断方向而不是按单帧像素——原来阈值是 4px（约 1.3dp），手指轻微抖动、惯性滚动末尾点停的回弹都能把条子弹出来，长文里尤其容易误触。现在是同方向位移累加、反向清零：往回滑累计够 40dp（约一行正文）才浮现，继续向下读累计 28dp 才收起，首尾常驻。另外 `maxValue` 变化时（切字号、正文图片加载完导致重排）会重置基准并清空累计，避免把「内容变高导致 scrollValue 被夹取」误判成用户回滑。
- **扫码导入**：入口挂在数据库页右上角 `+`（BottomSheet 三项：从文件选择 / 扫码导入 / 输入下载链接），不另占首页空间。扫码用 CameraX `LifecycleCameraController` + `PreviewView`，`ImageAnalysis` 取 `STRATEGY_KEEP_ONLY_LATEST`，直接把 YUV 的 Y 平面当灰度图交给 ZXing 的 `PlanarYUVLuminanceSource`，只允许 `QR_CODE`，不经过 Bitmap 转换。下载走 `HttpURLConnection` 流式写盘（不整包进内存），1 GB 上限；`contentLength` 与实际写入字节数对不上就当作断流抛错重进重试（最多 3 次，指数退避），404/非 SQLite 这类业务错误不重试。落到 `cacheDir` 后复用 `ImportService` 的三重校验再入库，最后删临时文件。中文输入法容易把 URL 打成全角，`normalize()` 会先做全角折半角。下载中数据库页显示进度卡片（已下载 / 总量 / 取消），下载结束会自动导入并询问是否切换。
- **局域网权限**：`targetSdk = 37`，而 Android 17 起「本地网络访问」对 targetSdk ≥ 37 的应用默认阻断，访问 `192.168.x.x` 这类内网地址要 `ACCESS_LOCAL_NETWORK` 运行时权限（属于「附近的设备」权限组）。不声明的话 `HttpURLConnection` 会被网络栈直接掐断，表现为超时、无异常、无弹窗，而浏览器因为自己适配过所以能正常下载。`data/LocalNetworkAccess.kt` 负责判断（只在 `SDK_INT >= 37` 时需要），扫码和手动输链接的入口统一在 `ShiyeReaderApp` 里过这道闸，`RemoteImportService.download()` 再兜一层，避免用户点了没反应。
- **配色固定不跟随壁纸**：`ui/theme/Theme.kt` 里给死了一套靛蓝色板（primary `#4E5E8B`、primaryContainer `#AFC0F4`、surface `#FAF8FE`、surfaceContainer `#EEEDF6`），不调 `dynamicLightColorScheme`。跟着 Material You 走的话同一份 APK 在壁纸偏暖的机器上会变成豆沙红，和设计稿完全两回事。
- **图标**：源文件是根目录的 `ic_launcher-source.png`（米白卡片 + 绿纸 + 珊瑚折角 + 45° 长投影），`tools/make_icon.py` 负责把它拆成自适应图标的两层。抠图不能按「离底色多远」算——卡片自带很淡的渐变和长投影，拿边缘取色当背景会把内圈亮部一起抠出来，变成一个方框；改成按 HSV 分离：饱和的算前景、中性且偏亮的算背景、投影用「强饱和像素当种子往邻域生长」做门槛，避免边缘长出孤立的杂点。长投影单独丢掉，因为它只适合原图那种卡片构图，进了圆形遮罩会被切成一条毛边斜带。抠完按 alpha 外接框重新居中，实心部分占 108 视口里的 50 个单位，四角到圆心 35.4 < 安全圆半径 36，圆形/方圆形/圆角矩形任何遮罩都不切边。启动画面（`values-v31`）单独引一份 `ic_splash_logo`，夜间是提亮版——如果直接用 `drawable-night` 覆盖前景层，桌面图标也会一起被改掉。`monochrome` 由同一份 alpha 剪影生成，供 Android 13+ 主题图标用。

## 验收自测（已在 Pixel 10 Pro / API 36 模拟器上走过）

- 空环境启动 → 空态 → 导入 `sample-large.db`（120 篇）→ 列表正常
- 搜索「斗罗」命中 12 篇，标题高亮，`清除筛选` 恢复全量
- 站点（机核）+ 状态（采集失败）组合筛选 → 3 篇；排序切换为「文章时间」降序生效
- 详情页正文按空行分段、字号可调、原文走 Custom Tabs、复制链接、删除二次确认
- 详情页悬浮操作条：向下阅读收起、往回滑够 40dp 才浮现、首尾常驻；小幅抖动/回弹/切字号不误触发
- 正文段间距按 1em 跟随字号（小/中/大三档疏密一致），段落之间不再是「贴着」的观感
- 单条/批量删除后 Snackbar「已删除 N 篇」+「撤销」→ 撤销后文章回到原位、计数恢复
- 导入第二个库 → Snackbar 询问切换 → 切换后文章数 120→40
- 删除当前库被拦截并提示；删除其他库成功并删除文件
- `.db` 文件关联已注册（`cmd package query-activities` 可查到 MainActivity）
- 数据库页 `+` → BottomSheet 三项正常；扫码页首次进入走权限引导 → 授权后相机预览 + 四角取景框正常
- `python tools/serve_db.py` 起服务，应用内「输入下载链接」下载 0.3 MB / 7.2 MB / 26 MB 三个库全部成功入库，进度卡片实时刷新，列表显示 `26.0 MB · 40 篇`
- 不合法链接（非 http、404、非 SQLite 文件）各有明确文案，不会污染库目录
- 单测覆盖：`HtmlTest`(15) + `RemoteImportTest`(10) + `QrDecoderTest`(3) + `RemoteDownloadTest`(5)，共 33 例全通过；`lintDebug` 0 error（30 条 warning 全是 AGP / 依赖版本提示）
- 图标：桌面抽屉、应用信息页（系统圆形遮罩）、日间/夜间启动画面四处都已核对，图案居中无切边；`monochrome` 剪影可辨

已知环境限制：Android 模拟器的 `10.0.2.2` 重定向通道下传 7 MB 以上文件会中途断流（服务端日志是 200 完成），真机 Wi-Fi 或 `adb reverse` 走 `127.0.0.1` 均正常；应用侧已加自动重试兜底。模拟器虚拟摄像头拍不到真实二维码，扫码解码由 `QrDecoderTest` 用 ZXing 编码二维码反向喂 YUV 验证。
