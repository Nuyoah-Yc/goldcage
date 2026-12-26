package com.scaffold.modules.desktop

import com.scaffold.modules.desktop.engine.ContainerSpec
import com.scaffold.modules.desktop.engine.DockerContainerEngine
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Duration

/** 用真实的 Docker 验证进程数限制。只创建一个随机命名、不联网的临时容器，结束后删除。 */
class ProcessLimitTest {

    @Test
    fun containersAreLimitedWhenTheyStart() {
        val engine = DockerContainerEngine("")
        if (engine.image(IMAGE) == null) engine.pull(IMAGE) {}
        val id = engine.create(
            ContainerSpec(name = "gctest-${System.nanoTime()}", image = IMAGE, networkMode = "none", entrypoint = listOf("sleep", "60"))
        )
        try {
            engine.start(id)
            assertThat(engine.exec(id, listOf("cat", "/sys/fs/cgroup/pids.max")).text.trim()).isEqualTo("16384")
            // 已在运行时再次启动不会出错
            engine.start(id)
        } finally {
            engine.stop(id, Duration.ZERO)
            engine.remove(id)
            engine.destroy()
        }
    }

    private companion object {
        const val IMAGE = "redis:7-alpine"
    }
}
