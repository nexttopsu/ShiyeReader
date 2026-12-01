package com.shiye.reader

import com.google.zxing.BarcodeFormat
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.shiye.reader.ui.scan.QrDecoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 验证 QR 解码链路：用 ZXing 自己生成二维码，再按相机的 YUV 灰度格式喂给解码器 */
class QrDecoderTest {

    private fun qrToYuv(text: String, size: Int = 320): ByteArray {
        val matrix: BitMatrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size)
        val data = ByteArray(size * size)
        for (y in 0 until size) {
            for (x in 0 until size) {
                // Y 平面：0 是黑，255 是白
                data[y * size + x] = if (matrix.get(x, y)) 0 else 255.toByte()
            }
        }
        return data
    }

    @Test
    fun `能解码局域网下载地址`() {
        val url = "http://192.168.1.5:8000/shiye.db"
        assertEquals(url, QrDecoder.decodeYuv(qrToYuv(url), 320, 320))
    }

    @Test
    fun `能解码长链接`() {
        val url = "https://example.com/download?file=collection-2026-12.db&token=abcdef123456"
        assertEquals(url, QrDecoder.decodeYuv(qrToYuv(url, 480), 480, 480))
    }

    @Test
    fun `纯色图返回 null 而不是抛异常`() {
        val blank = ByteArray(200 * 200) { 255.toByte() }
        assertNull(QrDecoder.decodeYuv(blank, 200, 200))
    }

    @Test
    fun `尺寸不合法时安全返回 null`() {
        assertNull(QrDecoder.decodeYuv(ByteArray(0), 0, 0))
        assertNull(QrDecoder.decodeYuv(ByteArray(10), 100, 100))
    }
}
