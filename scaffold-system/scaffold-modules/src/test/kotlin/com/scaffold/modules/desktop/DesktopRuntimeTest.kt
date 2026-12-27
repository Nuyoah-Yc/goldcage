package com.scaffold.modules.desktop

import com.scaffold.modules.desktop.domain.DesktopContainers
import com.scaffold.modules.desktop.domain.DesktopStatus
import com.scaffold.modules.desktop.domain.NetworkState
import com.scaffold.modules.desktop.domain.networkState
import com.scaffold.modules.desktop.domain.resolveStatus
import com.scaffold.modules.desktop.engine.ContainerSnapshot
import com.scaffold.modules.desktop.engine.DockerContainerEngine
import com.scaffold.modules.desktop.engine.decodeXwd
import com.scaffold.modules.desktop.engine.thumbnail
import com.scaffold.modules.desktop.service.DesktopOperator
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Instant
import javax.imageio.ImageIO

class DesktopRuntimeTest {

    private val t0: Instant = Instant.parse("2026-12-25T00:00:00Z")

    private fun container(state: String, health: String? = null, startedAt: Instant = t0, error: String? = null) =
        ContainerSnapshot(id = "c", name = "c", image = "i", imageId = "i", state = state, health = health, startedAt = startedAt, error = error, exitCode = 1)

    private fun status(gateway: ContainerSnapshot?, desktop: ContainerSnapshot?) = resolveStatus(DesktopContainers(gateway, desktop)).status

    @Test
    fun statusFollowsBothContainers() {
        val up = container("running", "healthy")
        assertThat(status(null, null)).isEqualTo(DesktopStatus.NOT_CREATED)
        assertThat(status(up, up)).isEqualTo(DesktopStatus.RUNNING)
        assertThat(status(up, container("running", "starting"))).isEqualTo(DesktopStatus.STARTING)
        assertThat(status(container("exited"), container("exited"))).isEqualTo(DesktopStatus.STOPPED)
        assertThat(status(container("created"), container("created"))).isEqualTo(DesktopStatus.STOPPED)
        assertThat(status(up, null)).isEqualTo(DesktopStatus.ERROR)
        assertThat(status(null, up)).isEqualTo(DesktopStatus.ERROR)
        assertThat(status(up, container("exited"))).isEqualTo(DesktopStatus.ERROR)
        assertThat(status(container("exited"), up)).isEqualTo(DesktopStatus.ERROR)
        assertThat(status(up, container("running", "unhealthy"))).isEqualTo(DesktopStatus.ERROR)
        assertThat(status(container("exited"), container("created", error = "端口已被占用"))).isEqualTo(DesktopStatus.ERROR)
    }

    /** 虚拟网络的容器出问题不影响桌面的状态。 */
    @Test
    fun virtualNetworkHasItsOwnState() {
        val up = container("running", "healthy")
        assertThat(resolveStatus(DesktopContainers(up, up, network = container("exited"))).status).isEqualTo(DesktopStatus.RUNNING)
        assertThat(DesktopContainers(null, null, network = up).complete).isFalse()
        assertThat(listOf(null, container("exited"), container("running", "starting"), up, container("running", "unhealthy"), container("restarting")).map(::networkState))
            .containsExactly(NetworkState.OFF, NetworkState.OFF, NetworkState.CONNECTING, NetworkState.CONNECTED, NetworkState.FAILED, NetworkState.FAILED)
    }

    @Test
    fun brokenSubscriptionProxyIsReported() {
        val up = container("running", "healthy")
        fun reason(proxy: ContainerSnapshot) = resolveStatus(DesktopContainers(up, up, proxy)).let { it.status to it.reason?.substringBefore('，') }

        assertThat(reason(up)).isEqualTo(DesktopStatus.RUNNING to null)
        assertThat(reason(container("exited"))).isEqualTo(DesktopStatus.ERROR to "订阅代理已停止")
        assertThat(reason(container("running", "unhealthy"))).isEqualTo(DesktopStatus.ERROR to "订阅代理没有响应")
        assertThat(resolveStatus(DesktopContainers(up, up, null, proxyMissing = true)).let { it.status to it.reason?.substringBefore('，') })
            .isEqualTo(DesktopStatus.ERROR to "订阅代理容器不存在")
        // 先停桌面再停代理，停止过程中不算异常
        assertThat(resolveStatus(DesktopContainers(container("exited"), container("exited"), up)).status).isEqualTo(DesktopStatus.STOPPED)
    }

    @Test
    fun restartedGatewayLeavesTheDesktopOffline() {
        val result = resolveStatus(DesktopContainers(container("running", "healthy", t0.plusSeconds(60)), container("running", "healthy", t0)))

        assertThat(result.status).isEqualTo(DesktopStatus.ERROR)
        assertThat(result.reason).contains("断网")
    }

    @Test
    fun engineErrorsBecomeReadable() {
        val port = """Status 500: {"message":"driver failed programming external connectivity on endpoint x: Bind for 127.0.0.1:3100 failed: port is already allocated"}"""
        assertThat(DockerContainerEngine.readable(port)).contains("3100").contains("占用")
        assertThat(DockerContainerEngine.readable("""{"message":"invalid mount config: bind source path does not exist: D:/none"}""")).isEqualTo("宿主机目录不存在：D:/none")
        assertThat(DockerContainerEngine.readable("""{"message":"something \"odd\""}""")).isEqualTo("something \"odd\"")
        assertThat(DockerContainerEngine.readable("Status 500: CreateFile D:\\none\\x: The device is not ready.\n")).startsWith("宿主机目录无法使用：D:\\none\\x")
        assertThat(DockerContainerEngine.readable("Status 409: conflict")).isEqualTo("conflict")
        assertThat(DockerContainerEngine.readable(null)).isNotBlank()
    }

    @Test
    fun logTimestampsAreStripped() {
        assertThat(DesktopOperator.withoutTimestamp("2026-12-25T09:30:01.123456789Z [init] 就绪")).isEqualTo("[init] 就绪")
        assertThat(DesktopOperator.withoutTimestamp("[init] 就绪")).isEqualTo("[init] 就绪")
        val gateway = "2026-12-25T10:14:21.1Z +0000 2026-12-25 10:14:21 \u001B[31mERROR\u001B[0m [\u001B[38;5;1m489235342\u001B[0m 6.55s] dns: exchange failed: i/o timeout"
        assertThat(DesktopOperator.gatewayError(gateway)).isEqualTo("dns: exchange failed: i/o timeout")
        assertThat(DesktopOperator.gatewayError("x ERROR[0003] connection refused")).isEqualTo("connection refused")
    }

    @Test
    fun screenshotsAreDecodedAndShrunk() {
        val images = listOf(3, 4).flatMap { bytes -> listOf(ByteOrder.LITTLE_ENDIAN, ByteOrder.BIG_ENDIAN).map { decodeXwd(xwd(1600, 900, bytes, it)) } }
        for (item in images) {
            assertThat(item.width to item.height).isEqualTo(1600 to 900)
            assertThat(item.getRGB(10, 10) and 0xffffff).isEqualTo(0xE02010)
            assertThat(item.getRGB(1500, 800) and 0xffffff).isEqualTo(0x1040F0)
        }
        val image = images.first()

        val small = ImageIO.read(ByteArrayInputStream(thumbnail(image, 640)))
        assertThat(small.width to small.height).isEqualTo(640 to 360)
        assertThat(small.getRGB(20, 20) shr 16 and 0xff).isGreaterThan(200)
    }

    @Test
    fun brokenScreenshotsAreRejected() {
        val valid = xwd(64, 64)
        assertThatThrownBy { decodeXwd(ByteArray(10)) }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { decodeXwd(valid.copyOf(valid.size - 1)) }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { decodeXwd(valid.clone().also { ByteBuffer.wrap(it).putInt(16, Int.MAX_VALUE) }) }.isInstanceOf(IllegalArgumentException::class.java)
    }

    /** 左半红、右半蓝；与真实桌面的输出一致：带颜色表，每行按 4 字节每像素留足空间，24 位像素时行尾是填充。 */
    private fun xwd(width: Int, height: Int, pixelBytes: Int = 3, order: ByteOrder = ByteOrder.LITTLE_ENDIAN): ByteArray {
        val colors = 256
        val header = 107
        val stride = width * 4
        val buffer = ByteBuffer.allocate(header + colors * 12 + stride * height)
        val byteOrder = if (order == ByteOrder.LITTLE_ENDIAN) 0 else 1
        listOf(header, 7, 2, 24, width, height, 0, byteOrder, 32, byteOrder, 8, pixelBytes * 8, stride, 5, 0xff0000, 0xff00, 0xff, 8, 256, colors, width, height, 0, 0, 0)
            .forEach(buffer::putInt)
        for (y in 0 until height) for (x in 0 until width) {
            val color = if (x < width / 2) 0xE02010 else 0x1040F0
            val bytes = listOf(color shr 16, color shr 8, color).map(Int::toByte)
            val pixel = if (order == ByteOrder.LITTLE_ENDIAN) bytes.reversed() + 0 else listOf<Byte>(0) + bytes
            val ordered = if (pixelBytes == 4) pixel else if (order == ByteOrder.LITTLE_ENDIAN) pixel.take(3) else pixel.takeLast(3)
            ordered.forEachIndexed { i, value -> buffer.put(header + colors * 12 + y * stride + x * pixelBytes + i, value) }
        }
        return buffer.array()
    }
}
