package com.scaffold.framework.security

import java.awt.BasicStroke
import java.awt.Color
import java.awt.RenderingHints
import java.awt.Shape
import java.awt.geom.AffineTransform
import java.awt.geom.Path2D
import java.awt.geom.PathIterator
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.util.concurrent.ThreadLocalRandom
import javax.imageio.ImageIO
import kotlin.math.sin

/**
 * 验证码图片：字符用下方的笔画数据绘制，不依赖系统字体，精简的运行镜像里也能生成。
 * 每个字符随机旋转、错切和波浪变形，并叠加干扰线。
 */
internal object CaptchaImage {

    /** 可用字符；去掉了容易看混的 0/O、1/I、2/Z、5/S、6/G、8/B、U/V、Q。 */
    val CHARS: String get() = GLYPHS.keys.joinToString("")

    fun png(code: String): ByteArray {
        val random = ThreadLocalRandom.current()
        val image = BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB)
        val graphics = image.createGraphics()
        graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        graphics.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
        graphics.color = BACKGROUND
        graphics.fillRect(0, 0, WIDTH, HEIGHT)
        graphics.stroke = BasicStroke(STROKE, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)

        val cell = (WIDTH - PADDING * 2) / code.length.toDouble()
        val phase = random.nextDouble(Math.PI * 2)
        code.forEachIndexed { index, char ->
            val scale = random.nextDouble(3.5, 4.1)
            val transform = AffineTransform().apply {
                translate(PADDING + cell * (index + 0.5) + random.nextDouble(-4.0, 4.0), HEIGHT / 2.0 + random.nextDouble(-6.0, 6.0))
                rotate(Math.toRadians(random.nextDouble(-22.0, 22.0)))
                shear(random.nextDouble(-0.18, 0.18), 0.0)
                scale(scale, scale)
                translate(-GLYPH_WIDTH / 2, -GLYPH_HEIGHT / 2)
            }
            graphics.color = INKS[random.nextInt(INKS.size)]
            graphics.draw(wave(transform.createTransformedShape(GLYPHS.getValue(char)), phase))
        }
        graphics.stroke = BasicStroke(NOISE_STROKE, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        repeat(NOISE_LINES) {
            graphics.color = INKS[random.nextInt(INKS.size)]
            val line = Path2D.Double()
            line.moveTo(random.nextDouble(-10.0, 30.0), random.nextDouble(HEIGHT * 0.15, HEIGHT * 0.85))
            line.curveTo(
                random.nextDouble(WIDTH * 0.2, WIDTH * 0.5), random.nextDouble(0.0, HEIGHT.toDouble()),
                random.nextDouble(WIDTH * 0.5, WIDTH * 0.8), random.nextDouble(0.0, HEIGHT.toDouble()),
                random.nextDouble(WIDTH - 30.0, WIDTH + 10.0), random.nextDouble(HEIGHT * 0.15, HEIGHT * 0.85),
            )
            graphics.draw(line)
        }
        graphics.dispose()
        return ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
    }

    /** 沿水平方向按正弦上下错动，整张图共用一个相位，字符之间的变形是连续的。 */
    private fun wave(shape: Shape, phase: Double): Shape {
        val result = Path2D.Double()
        val point = DoubleArray(6)
        val segments = shape.getPathIterator(null, 0.4)
        while (!segments.isDone) {
            val type = segments.currentSegment(point)
            val y = point[1] + sin(point[0] / WIDTH * Math.PI * 4 + phase) * WAVE_HEIGHT
            if (type == PathIterator.SEG_MOVETO) result.moveTo(point[0], y) else result.lineTo(point[0], y)
            segments.next()
        }
        return result
    }

    /** 笔画数据转路径：M 起笔、L 直线、Q 二次曲线，坐标系为 10 × 14。 */
    private fun parse(data: String): Path2D {
        val path = Path2D.Double()
        for (token in data.split(' ').chunkedByCommand()) {
            val points = token.drop(1).flatMap { pair -> pair.split(',').map(String::toDouble) }
            when (token[0]) {
                "M" -> path.moveTo(points[0], points[1])
                "L" -> path.lineTo(points[0], points[1])
                "Q" -> path.quadTo(points[0], points[1], points[2], points[3])
            }
        }
        return path
    }

    private fun List<String>.chunkedByCommand(): List<List<String>> {
        val commands = mutableListOf<MutableList<String>>()
        for (part in this) {
            if (part[0].isLetter()) commands += mutableListOf(part.take(1), part.drop(1)) else commands.last() += part
        }
        return commands
    }

    private const val WIDTH = 240
    private const val HEIGHT = 80
    private const val PADDING = 16.0
    private const val GLYPH_WIDTH = 10.0
    private const val GLYPH_HEIGHT = 14.0
    private const val STROKE = 6.5f
    private const val NOISE_STROKE = 3.5f
    private const val WAVE_HEIGHT = 4.0
    private const val NOISE_LINES = 2
    private val BACKGROUND = Color(0xF3F6FA)
    private val INKS = listOf(Color(0x1F3A5F), Color(0x3B4A5A), Color(0x236DE9), Color(0x3F7A1A), Color(0x7A3E8E))

    private val GLYPHS: Map<Char, Path2D> = mapOf(
        'A' to "M0,14 L5,0 L10,14 M2,9 L8,9",
        'C' to "M10,2.5 Q8.5,0 5,0 Q0,0 0,7 Q0,14 5,14 Q8.5,14 10,11.5",
        'D' to "M0,0 L0,14 L4,14 Q10,14 10,7 Q10,0 4,0 L0,0",
        'E' to "M9,0 L0,0 L0,14 L9,14 M0,7 L7,7",
        'F' to "M9,0 L0,0 L0,14 M0,7 L7,7",
        'H' to "M0,0 L0,14 M10,0 L10,14 M0,7 L10,7",
        'J' to "M8,0 L8,10 Q8,14 4,14 Q0,14 0,10",
        'K' to "M0,0 L0,14 M9,0 L0,8 M3,5.5 L10,14",
        'L' to "M0,0 L0,14 L9,14",
        'M' to "M0,14 L0,0 L5,8 L10,0 L10,14",
        'N' to "M0,14 L0,0 L10,14 L10,0",
        'P' to "M0,14 L0,0 L6,0 Q10,0 10,4 Q10,8 6,8 L0,8",
        'R' to "M0,14 L0,0 L6,0 Q10,0 10,4 Q10,8 6,8 L0,8 M5,8 L10,14",
        'T' to "M0,0 L10,0 M5,0 L5,14",
        'U' to "M0,0 L0,9 Q0,14 5,14 Q10,14 10,9 L10,0",
        'W' to "M0,0 L2.5,14 L5,5 L7.5,14 L10,0",
        'X' to "M0,0 L10,14 M10,0 L0,14",
        'Y' to "M0,0 L5,7 L10,0 M5,7 L5,14",
        '2' to "M0.5,3.5 Q0.5,0 5,0 Q9.5,0 9.5,3.5 Q9.5,6 6,8.5 L0,14 L10,14",
        '3' to "M0.5,1.5 Q2,0 5,0 Q9.5,0 9.5,3.5 Q9.5,7 4.5,7 Q10,7 10,10.5 Q10,14 5,14 Q1.5,14 0,12",
        '4' to "M7,14 L7,0 L0,10 L10,10",
        '5' to "M9,0 L1.5,0 L1,6.5 Q3,5.5 5,5.5 Q10,5.5 10,9.75 Q10,14 5,14 Q1.5,14 0,12",
        '6' to "M9,1.5 Q7.5,0 5.5,0 Q0,0 0,9 Q0,14 5,14 Q10,14 10,9.75 Q10,5.5 5,5.5 Q1,5.5 0,9",
        '7' to "M0,0 L10,0 L4,14",
        '8' to "M5,6.8 Q0.7,6.8 0.7,3.4 Q0.7,0 5,0 Q9.3,0 9.3,3.4 Q9.3,6.8 5,6.8 Q0,6.8 0,10.4 Q0,14 5,14 Q10,14 10,10.4 Q10,6.8 5,6.8",
        '9' to "M1,12.5 Q2.5,14 4.5,14 Q10,14 10,5 Q10,0 5,0 Q0,0 0,4.25 Q0,8.5 5,8.5 Q9,8.5 10,5",
    ).mapValues { parse(it.value) }
}
