package com.scaffold.admin

import com.scaffold.framework.file.FileProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.client.TestRestTemplate
import org.springframework.http.HttpEntity
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.jdbc.core.JdbcTemplate
import java.nio.file.Files
import java.nio.file.Path

@SpringBootTest(
    classes = [ScaffoldAdminApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = ["spring.servlet.multipart.max-file-size=64KB"],
)
class FileApiTest {

    @Autowired
    private lateinit var restTemplate: TestRestTemplate

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var fileProperties: FileProperties

    @Test
    fun uploadDownloadListAndDelete() {
        val headers = adminHeaders()
        val name = "合同 ${System.nanoTime()}.PDF"
        val content = "%PDF-测试内容".toByteArray()

        val uploaded = dataOf(upload(name, content, headers).body)
        assertThat(uploaded).containsEntry("name", name).containsEntry("contentType", "application/pdf").containsEntry("size", content.size)
        val url = uploaded["url"].toString()
        assertThat(url).matches("/api/files/[0-9a-f]{32}\\.pdf")

        val download = restTemplate.exchange(url, HttpMethod.GET, HttpEntity<Any>(headers), ByteArray::class.java)
        assertThat(download.body).isEqualTo(content)
        assertThat(download.headers.contentDisposition.isAttachment).isTrue()
        assertThat(download.headers.contentDisposition.filename).isEqualTo(name)
        assertThat(download.headers.getFirst("X-Content-Type-Options")).isEqualTo("nosniff")
        // 未登录不能下载
        assertThat(restTemplate.exchange(url, HttpMethod.GET, HttpEntity.EMPTY, MAP_TYPE).statusCode).isEqualTo(HttpStatus.UNAUTHORIZED)

        val keyword = name.substringAfter(' ').substringBefore('.')
        val row = rowsOf(dataOf(restTemplate.getJson("/api/files?keyword=$keyword&sortField=size&sortOrder=desc", headers).body)).single()
        assertThat(row).containsEntry("name", name).containsEntry("url", url).containsEntry("createBy", "admin")
        assertThat(restTemplate.getSheet("/api/files/export?keyword=$keyword", headers).drop(1).map { it[0] }).containsExactly(name)
        // 操作日志只记文件名和大小
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT request_params FROM sys_oper_log WHERE module = '文件管理' AND action = '上传' AND request_params LIKE ?",
                String::class.java, "%$keyword%",
            )
        ).isEqualTo("""[{"fileName":"$name","size":${content.size}}]""")

        val storageName = url.substringAfterLast('/')
        val stored = Path.of(fileProperties.dir, storageName.take(2), storageName)
        assertThat(Files.exists(stored)).isTrue()
        assertThat(restTemplate.exchangeJson("/api/files/${uploaded["id"]}", HttpMethod.DELETE, null, headers).statusCode).isEqualTo(HttpStatus.OK)
        assertThat(Files.exists(stored)).isFalse()
        assertThat(restTemplate.getJson(url, headers).body).containsEntry("message", "文件不存在或已删除")
    }

    @Test
    fun rejectsUnsafeOrInvalidFiles() {
        val headers = adminHeaders()

        assertThat(upload("page.html", "<script>".toByteArray(), headers).body!!["message"].toString()).startsWith("不支持上传该类型的文件")
        assertThat(upload("noext", "x".toByteArray(), headers).body!!["message"].toString()).startsWith("不支持上传该类型的文件")
        assertThat(upload("empty.txt", ByteArray(0), headers).body).containsEntry("message", "文件内容为空")
        val tooLarge = upload("big.txt", ByteArray(65 * 1024), headers)
        assertThat(tooLarge.statusCode).isEqualTo(HttpStatus.BAD_REQUEST)
        assertThat(tooLarge.body).containsEntry("message", "文件超过大小上限 64KB")
        assertThat(restTemplate.exchangeJson("/api/files", HttpMethod.POST, mapOf("file" to "x"), headers).body).containsEntry("message", "请选择要上传的文件")
    }

    @Test
    fun clientPathIsStrippedFromFileName() {
        val headers = adminHeaders()

        val uploaded = dataOf(upload("..\\..\\etc\\note.txt", "x".toByteArray(), headers).body)

        assertThat(uploaded).containsEntry("name", "note.txt")
        restTemplate.exchangeJson("/api/files/${uploaded["id"]}", HttpMethod.DELETE, null, headers)
    }

    @Test
    fun uploadRequiresLoginAndManagementRequiresPermission() {
        assertThat(upload("a.txt", "x".toByteArray(), HttpHeaders()).statusCode).isEqualTo(HttpStatus.UNAUTHORIZED)

        val username = "file_plain_${System.nanoTime()}"
        val admin = adminHeaders()
        val id = idOf(restTemplate.exchangeJson("/api/system/users", HttpMethod.POST, mapOf("username" to username, "nickname" to "无权限", "password" to "pass-word"), admin).body)
        val plain = bearerHeaders(TestAuthClient.login(restTemplate, username, "pass-word"))
        val uploaded = dataOf(upload("a.txt", "x".toByteArray(), plain).body)

        assertThat(restTemplate.getJson("/api/files", plain).statusCode).isEqualTo(HttpStatus.FORBIDDEN)
        assertThat(restTemplate.exchangeJson("/api/files/${uploaded["id"]}", HttpMethod.DELETE, null, plain).statusCode).isEqualTo(HttpStatus.FORBIDDEN)

        restTemplate.exchangeJson("/api/files/${uploaded["id"]}", HttpMethod.DELETE, null, admin)
        restTemplate.exchangeJson("/api/system/users/$id", HttpMethod.DELETE, null, admin)
    }

    private fun upload(name: String, content: ByteArray, headers: HttpHeaders): ResponseEntity<JsonMap> =
        restTemplate.uploadFile("/api/files", name, content, headers)

    private fun adminHeaders() = bearerHeaders(TestAuthClient.login(restTemplate, "admin", "admin123"))
}
