package com.scaffold.modules.desktop.engine

import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam

private const val HEADER_FIELDS = 25
private const val COLOR_BYTES = 12
private const val MAX_SIDE = 16_384

/**
 * 解析 `xwd` 输出的 X11 屏幕截图。桌面镜像里只有这个截图工具，图片的缩放和压缩放在后端完成。
 * 支持 24 位色深下每像素 24 位或 32 位两种排列；每行末尾可能有填充，换行以文件头的每行字节数为准。
 */
fun decodeXwd(data: ByteArray): BufferedImage {
    require(data.size > HEADER_FIELDS * 4) { "截图内容不完整" }
    // 文件头固定为大端序
    val header = ByteBuffer.wrap(data).asIntBuffer()
    val headerSize = header[0]
    val width = header[4]
    val height = header[5]
    val littleEndian = header[7] == 0
    val pixelBytes = header[11] / 8
    val bytesPerLine = header[12]
    val colors = header[19]
    require(width in 1..MAX_SIDE && height in 1..MAX_SIDE && colors in 0..65_536) { "截图尺寸异常" }
    require(header[1] == 7 && pixelBytes in 3..4 && header[11] % 8 == 0 && bytesPerLine >= width * pixelBytes) { "不支持的截图格式" }
    val offset = headerSize.toLong() + colors * COLOR_BYTES
    require(headerSize >= HEADER_FIELDS * 4 && offset + bytesPerLine.toLong() * height <= data.size) { "截图内容不完整" }

    val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
    val pixels = (image.raster.dataBuffer as DataBufferInt).data
    // 小端序为 B G R [填充]，大端序为 [填充] R G B
    val red = if (littleEndian) 2 else pixelBytes - 3
    val blue = if (littleEndian) 0 else pixelBytes - 1
    val green = if (littleEndian) 1 else pixelBytes - 2
    for (y in 0 until height) {
        var source = offset.toInt() + y * bytesPerLine
        var target = y * width
        repeat(width) {
            pixels[target++] = (data[source + red].toInt() and 0xff shl 16) or (data[source + green].toInt() and 0xff shl 8) or (data[source + blue].toInt() and 0xff)
            source += pixelBytes
        }
    }
    return image
}

/** 等比缩小到不超过 [maxWidth]，输出 JPEG。逐级减半再收尾，避免一次缩得太多时文字和细线断裂。 */
fun thumbnail(image: BufferedImage, maxWidth: Int, quality: Float = 0.8f): ByteArray {
    var current = image
    val target = minOf(maxWidth, image.width)
    while (current.width > target) {
        val width = maxOf(target, current.width / 2)
        val height = maxOf(1, Math.round(current.height * (width.toDouble() / current.width)).toInt())
        val next = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val graphics = next.createGraphics()
        graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        graphics.drawImage(current, 0, 0, width, height, null)
        graphics.dispose()
        current = next
    }
    val output = ByteArrayOutputStream()
    val writer = ImageIO.getImageWritersByFormatName("jpeg").next()
    try {
        ImageIO.createImageOutputStream(output).use { stream ->
            writer.output = stream
            val params = writer.defaultWriteParam.apply {
                compressionMode = ImageWriteParam.MODE_EXPLICIT
                compressionQuality = quality
            }
            writer.write(null, IIOImage(current, null, null), params)
        }
    } finally {
        writer.dispose()
    }
    return output.toByteArray()
}
