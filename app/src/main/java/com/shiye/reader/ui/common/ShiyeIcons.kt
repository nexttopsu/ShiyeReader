package com.shiye.reader.ui.common

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * 手绘的几个图标：只用 material-icons-core 里没有的那几个，
 * 避免引入 material-icons-extended（那会把 dex 撑到 60MB+，拖慢启动）。
 */
object ShiyeIcons {

    val FilterList: ImageVector by lazy {
        icon("FilterList") {
            fill("M4,6 h16 v2 h-16 z")
            fill("M7,11 h10 v2 h-10 z")
            fill("M10,16 h4 v2 h-4 z")
        }
    }

    val SelectAll: ImageVector by lazy {
        icon("SelectAll") {
            line("M4,4 h16 v16 h-16 z", 1.7f)
            line("M8,12.4 l2.8,2.8 l5.2,-6", 1.9f)
        }
    }

    /**
     * 数据库 / 存储：三条分离的条带，各自左侧挖一个指示灯孔。
     *
     * 早前是三个 y 轴互相重叠 0.1 的实心圆角矩形（4.5~9.7、9.6~14.8、14.7~19.9），
     * 叠起来等于一整块 4.5~19.9 的实心色块，24dp 下就是一个方块 —— 所以这里让出
     * 2 个单位的间隙，并用 EvenOdd 把圆孔挖成透空，形状才认得出来。
     */
    val Storage: ImageVector by lazy {
        icon("Storage") {
            fill(
                evenOdd = true,
                pathData = listOf(
                    "M4,4 h16 a1,1 0 0 1 1,1 v2 a1,1 0 0 1 -1,1 h-16 a1,1 0 0 1 -1,-1 v-2 a1,1 0 0 1 1,-1 z",
                    "M5.8,5.15 a0.85,0.85 0 1 1 -0.01,0 z",
                    "M4,10 h16 a1,1 0 0 1 1,1 v2 a1,1 0 0 1 -1,1 h-16 a1,1 0 0 1 -1,-1 v-2 a1,1 0 0 1 1,-1 z",
                    "M5.8,11.15 a0.85,0.85 0 1 1 -0.01,0 z",
                    "M4,16 h16 a1,1 0 0 1 1,1 v2 a1,1 0 0 1 -1,1 h-16 a1,1 0 0 1 -1,-1 v-2 a1,1 0 0 1 1,-1 z",
                    "M5.8,17.15 a0.85,0.85 0 1 1 -0.01,0 z"
                ).joinToString(" ")
            )
        }
    }

    val UploadFile: ImageVector by lazy {
        icon("UploadFile") {
            line("M6.5,3 h7.5 l5.5,5.5 v12 a1.8,1.8 0 0 1 -1.8,1.8 h-11.4 a1.8,1.8 0 0 1 -1.8,-1.8 v-15.7 a1.8,1.8 0 0 1 1.8,-1.8 z", 1.7f)
            line("M14,3 v5.5 h5.5", 1.7f)
            line("M12,18.5 v-6", 1.8f)
            line("M9.4,14.9 l2.6,-2.6 l2.6,2.6", 1.8f)
        }
    }

    val FormatSize: ImageVector by lazy {
        icon("FormatSize") {
            line("M2.5,18 L6.6,6 L10.7,18", 1.8f)
            line("M4.1,14 h5", 1.8f)
            line("M13.5,18 L16,11 L18.5,18", 1.7f)
            line("M14.4,15.6 h3.2", 1.7f)
        }
    }

    /** 解析方式：三条长短不一的横线，读作「正文分段」 */
    val Paragraph: ImageVector by lazy {
        icon("Paragraph") {
            line("M4,6.4 h16", 1.8f)
            line("M4,11.6 h16", 1.8f)
            line("M4,16.8 h9", 1.8f)
        }
    }

    val ContentCopy: ImageVector by lazy {
        icon("ContentCopy") {
            line("M9.5,9 h9 a1.8,1.8 0 0 1 1.8,1.8 v9 a1.8,1.8 0 0 1 -1.8,1.8 h-9 a1.8,1.8 0 0 1 -1.8,-1.8 v-9 a1.8,1.8 0 0 1 1.8,-1.8 z", 1.7f)
            line("M14.7,6.2 v-0.9 a1.8,1.8 0 0 0 -1.8,-1.8 h-9 a1.8,1.8 0 0 0 -1.8,1.8 v9 a1.8,1.8 0 0 0 1.8,1.8 h0.9", 1.7f)
        }
    }

    val OpenInNew: ImageVector by lazy {
        icon("OpenInNew") {
            line("M13,3.2 h7.8 v7.8", 1.8f)
            line("M20.2,3.8 L11.4,12.6", 1.8f)
            line("M19,13.6 v5.4 a1.8,1.8 0 0 1 -1.8,1.8 h-12.4 a1.8,1.8 0 0 1 -1.8,-1.8 v-12.4 a1.8,1.8 0 0 1 1.8,-1.8 h5.4", 1.8f)
        }
    }

    val MenuBook: ImageVector by lazy {
        icon("MenuBook") {
            line("M12,6.6 c-1.9,-1.5 -4.4,-2 -8,-2 v13.6 c3.6,0 6.1,0.5 8,2 c1.9,-1.5 4.4,-2 8,-2 v-13.6 c-3.6,0 -6.1,0.5 -8,2 z", 1.7f)
            line("M12,6.6 v13.6", 1.7f)
        }
    }

    /** 书签（未收藏）：只描边，和底栏「收藏」共用 */
    val Bookmark: ImageVector by lazy {
        icon("Bookmark") {
            line(BOOKMARK_PATH, 1.7f)
        }
    }

    /** 书签（已收藏）：实心，和描边版是同一个外形，切换时不会跳动 */
    val BookmarkFilled: ImageVector by lazy {
        icon("BookmarkFilled") {
            fill(BOOKMARK_PATH)
        }
    }

    private const val BOOKMARK_PATH =
        "M6.6,3.8 h10.8 a1.4,1.4 0 0 1 1.4,1.4 v15.2 l-6.8,-4.3 l-6.8,4.3 v-15.2 a1.4,1.4 0 0 1 1.4,-1.4 z"

    val SearchOff: ImageVector by lazy {
        icon("SearchOff") {
            line("M10.6,3.6 a7,7 0 1 1 -0.01,0", 1.8f)
            line("M15.8,15.8 L20.5,20.5", 1.8f)
            line("M3.5,3.5 L20.5,20.5", 1.6f)
        }
    }

    /** 扫码：四个角 + 中间扫描线 */
    val QrCodeScanner: ImageVector by lazy {
        icon("QrCodeScanner") {
            line("M4,9 V4 h5", 1.9f)
            line("M20,9 V4 h-5", 1.9f)
            line("M4,15 V20 h5", 1.9f)
            line("M20,15 V20 h-5", 1.9f)
            line("M3.5,12 h17", 1.9f)
        }
    }

    val Flashlight: ImageVector by lazy {
        icon("Flashlight") {
            fill("M9,3 h6 v3.6 h-6 z")
            line("M10.2,6.6 h3.6 l0.9,3.2 v8.4 l-0.9,3.2 h-3.6 l-0.9,-3.2 v-8.4 z", 1.7f)
        }
    }

    /** 手动输入链接：两个链环 */
    val Link: ImageVector by lazy {
        icon("Link") {
            line("M9.6,14.4 l4.8,-4.8", 1.9f)
            line("M8.3,11.1 l-1.8,1.8 a3.35,3.35 0 0 0 4.7,4.7 l1.8,-1.8", 1.7f)
            line("M15.7,12.9 l1.8,-1.8 a3.35,3.35 0 0 0 -4.7,-4.7 l-1.8,1.8", 1.7f)
        }
    }

    private fun icon(name: String, build: ImageVector.Builder.() -> Unit): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply(build).build()

    private fun ImageVector.Builder.fill(pathData: String, evenOdd: Boolean = false) {
        addPath(
            pathData = addPathNodes(pathData),
            pathFillType = if (evenOdd) PathFillType.EvenOdd else PathFillType.NonZero,
            fill = SolidColor(Color.Black)
        )
    }

    private fun ImageVector.Builder.line(pathData: String, width: Float) {
        addPath(
            pathData = addPathNodes(pathData),
            stroke = SolidColor(Color.Black),
            strokeLineWidth = width,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        )
    }
}
