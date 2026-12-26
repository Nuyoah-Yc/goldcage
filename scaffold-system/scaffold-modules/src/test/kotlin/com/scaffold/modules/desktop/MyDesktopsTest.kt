package com.scaffold.modules.desktop

import com.scaffold.modules.desktop.domain.AssignedDesktop
import com.scaffold.modules.desktop.domain.DesktopStatus
import com.scaffold.modules.desktop.domain.RuntimeView
import com.scaffold.modules.desktop.domain.myDesktop
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class MyDesktopsTest {

    private fun view(status: DesktopStatus, step: String? = null, error: String? = null, warning: String? = null, pending: Boolean = false) =
        myDesktop(AssignedDesktop(1, "桌面"), RuntimeView(1, status, step, error, warning, pendingRestart = pending))

    @Test
    fun statusIsTranslatedForPeopleWhoOnlyUseTheDesktop() {
        assertThat(view(DesktopStatus.NOT_CREATED).status).isEqualTo(DesktopStatus.STOPPED)
        assertThat(myDesktop(AssignedDesktop(1, "桌面"), null).status).isEqualTo(DesktopStatus.UNKNOWN)
        assertThat(view(DesktopStatus.RUNNING, pending = true).pendingRestart).isTrue()
        assertThat(view(DesktopStatus.STOPPED, pending = true).pendingRestart).describedAs("启动时会自动应用").isFalse()
    }

    /** 原始错误可能带有代理地址、镜像名和容器日志。 */
    @Test
    fun rawErrorsAndLogsAreNotPassedOn() {
        assertThat(view(DesktopStatus.STARTING, step = "正在等待桌面就绪：downloading https://internal/x").step).isEqualTo("正在等待桌面就绪")
        assertThat(view(DesktopStatus.STARTING, error = "旧错误").problem).isNull()
        val broken = listOf(
            view(DesktopStatus.ERROR, step = "退出码 137"), view(DesktopStatus.STOPPED, error = "连不上 10.0.0.8:7890"), view(DesktopStatus.RUNNING, warning = "上游代理 10.0.0.8:7890 连不上"),
        )
        assertThat(broken).allSatisfy { assertThat(it.problem).contains("联系管理员").doesNotContain("137", "10.0.0.8"); assertThat(it.step).isNull() }
        assertThat(view(DesktopStatus.RUNNING).problem).isNull()
    }
}
