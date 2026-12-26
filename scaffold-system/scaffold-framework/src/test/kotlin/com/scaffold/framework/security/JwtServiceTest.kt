package com.scaffold.framework.security

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.security.SecureRandom
import java.util.HexFormat

class JwtServiceTest {

    @Test
    fun rejectsMissingBlankAndShortSecretsAtConstruction() {
        for (secret in listOf(null, "", " ".repeat(32), randomSecret().substring(1))) {
            assertThatThrownBy { JwtService(secret, 7200) }
                .isInstanceOf(IllegalArgumentException::class.java)
                .hasMessageContaining("JWT_SECRET")
        }
    }

    @Test
    fun signsAndVerifiesTokensWithAMinimumLengthSecret() {
        val service = JwtService(randomSecret(), 7200)

        val token = service.generateToken(1L, "admin")

        assertThat(service.parseUsername(token)).isEqualTo("admin")
        assertThat(service.parseUsername("invalid-token")).isNull()
    }

    @Test
    fun measuresSecretLengthInUtf8Bytes() {
        assertThatThrownBy { JwtService("密".repeat(10), 7200) }
            .isInstanceOf(IllegalArgumentException::class.java)
        val service = JwtService("密".repeat(11), 7200)

        assertThat(service.parseUsername(service.generateToken(1L, "admin"))).isEqualTo("admin")
    }

    @Test
    fun rejectsTokensSignedWithAnotherSecret() {
        val signer = JwtService(randomSecret(), 7200)
        val verifier = JwtService(randomSecret(), 7200)

        assertThat(verifier.parseUsername(signer.generateToken(1L, "admin"))).isNull()
    }

    private fun randomSecret(): String {
        val bytes = ByteArray(16)
        SecureRandom().nextBytes(bytes)
        return HexFormat.of().formatHex(bytes)
    }
}
