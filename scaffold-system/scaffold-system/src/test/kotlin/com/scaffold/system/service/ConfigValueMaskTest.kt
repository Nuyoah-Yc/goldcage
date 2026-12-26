package com.scaffold.system.service

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class ConfigValueMaskTest {

    @Test
    fun hidesEveryCharacterOfSecretValues() {
        for (key in listOf("sys.user.initPassword", "sys.sms.secret", "SYS.SMS.TOKEN", "sys.oss.accessKey", "sys.oss.api_key")) {
            assertThat(ConfigValueMask.display(key, "abc")).describedAs(key).isEqualTo("••••••")
        }
    }

    @Test
    fun keepsOrdinaryAndSwitchValues() {
        assertThat(ConfigValueMask.display("sys.index.appearance", "light")).isEqualTo("light")
        assertThat(ConfigValueMask.display("sys.account.captchaEnabled", "true")).isEqualTo("true")
        assertThat(ConfigValueMask.display("sys.login.tokenRefresh", "false")).isEqualTo("false")
    }
}
