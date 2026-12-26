package com.scaffold.admin

import com.scaffold.framework.security.CaptchaService
import org.assertj.core.api.Assertions.assertThat
import org.dhatim.fastexcel.reader.ReadableWorkbook
import org.springframework.boot.test.web.client.TestRestTemplate
import org.springframework.core.ParameterizedTypeReference
import org.springframework.core.io.ByteArrayResource
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.http.HttpEntity
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.stereotype.Component
import org.springframework.util.LinkedMultiValueMap
import java.io.ByteArrayInputStream

/** 集成测试共用：JSON 对象响应体类型。 */
typealias JsonMap = Map<String, Any?>

val MAP_TYPE = object : ParameterizedTypeReference<JsonMap>() {}

/** 接口只返回验证码图片，测试从 Redis 读取对应的字符。 */
@Component
class CaptchaCodes(redisTemplate: StringRedisTemplate) {

    init {
        redis = redisTemplate
    }

    companion object {
        private lateinit var redis: StringRedisTemplate

        fun of(uuid: Any?): String = checkNotNull(redis.opsForValue().get(CaptchaService.KEY_PREFIX + uuid)) { "验证码不存在" }
    }
}

/** 先取验证码再登录，与前端登录流程一致。 */
object TestAuthClient {

    fun login(restTemplate: TestRestTemplate, username: String, password: String): String {
        val response = loginResponse(restTemplate, username, password)

        assertThat(response.statusCode).isEqualTo(HttpStatus.OK)
        val data = dataOf(response.body)
        assertThat(data).containsKeys("token", "expiresIn")
        return data["token"] as String
    }

    fun loginResponse(restTemplate: TestRestTemplate, username: String, password: String): ResponseEntity<JsonMap> {
        val captcha = dataOf(restTemplate.exchange("/api/auth/captcha", HttpMethod.GET, HttpEntity.EMPTY, MAP_TYPE).body)

        return restTemplate.exchange(
            "/api/auth/login",
            HttpMethod.POST,
            HttpEntity(
                mapOf(
                    "username" to username,
                    "password" to password,
                    "captcha" to CaptchaCodes.of(captcha["uuid"]),
                    "captchaUuid" to captcha["uuid"],
                )
            ),
            MAP_TYPE,
        )
    }
}

fun bearerHeaders(token: String): HttpHeaders = HttpHeaders().apply { setBearerAuth(token) }

/** 断言统一响应 code=200 并取出对象型 data。 */
@Suppress("UNCHECKED_CAST")
fun dataOf(body: JsonMap?): JsonMap {
    assertThat(body).containsEntry("code", 200)
    return body!!["data"] as JsonMap
}

/** 断言统一响应 code=200 并取出列表型 data。 */
@Suppress("UNCHECKED_CAST")
fun listDataOf(body: JsonMap?): List<JsonMap> {
    assertThat(body).containsEntry("code", 200)
    return body!!["data"] as List<JsonMap>
}

/** 取分页结果中的 rows。 */
fun rowsOf(page: JsonMap): List<JsonMap> = mapList(page["rows"])

@Suppress("UNCHECKED_CAST")
fun mapList(value: Any?): List<JsonMap> = value as List<JsonMap>

fun idOf(body: JsonMap?): Long = (dataOf(body)["id"] as Number).toLong()

fun TestRestTemplate.exchangeJson(path: String, method: HttpMethod, body: Any?, headers: HttpHeaders): ResponseEntity<JsonMap> =
    exchange(path, method, HttpEntity(body, headers), MAP_TYPE)

fun TestRestTemplate.getJson(path: String, headers: HttpHeaders): ResponseEntity<JsonMap> =
    exchangeJson(path, HttpMethod.GET, null, headers)

val XLSX: MediaType = MediaType.valueOf("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")

/** 取导出的 xlsx：断言响应类型后返回各行单元格文本，首行为表头。 */
fun TestRestTemplate.getSheet(path: String, headers: HttpHeaders): List<List<String>> {
    val response = exchange(path, HttpMethod.GET, HttpEntity<Any>(headers), ByteArray::class.java)
    assertThat(response.statusCode).isEqualTo(HttpStatus.OK)
    assertThat(response.headers.contentType).isEqualTo(XLSX)
    assertThat(response.headers.contentDisposition.isAttachment).isTrue()
    return sheetRows(response.body!!)
}

fun sheetRows(content: ByteArray): List<List<String>> = ReadableWorkbook(ByteArrayInputStream(content)).use { workbook ->
    workbook.firstSheet.read().map { row -> (0 until row.cellCount).map { row.getCellText(it) } }
}

/** 以表单方式上传单个文件，字段名为 file。 */
fun TestRestTemplate.uploadFile(path: String, name: String, content: ByteArray, headers: HttpHeaders): ResponseEntity<JsonMap> {
    val resource = object : ByteArrayResource(content) {
        override fun getFilename(): String = name
    }
    val multipartHeaders = HttpHeaders().apply {
        putAll(headers)
        contentType = MediaType.MULTIPART_FORM_DATA
    }
    val form = LinkedMultiValueMap<String, Any>().apply { add("file", resource) }
    return exchange(path, HttpMethod.POST, HttpEntity(form, multipartHeaders), MAP_TYPE)
}
