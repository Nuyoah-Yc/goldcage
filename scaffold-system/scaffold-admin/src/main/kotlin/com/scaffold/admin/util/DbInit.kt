package com.scaffold.admin.util

import java.sql.Connection
import java.sql.DriverManager
import java.util.Properties

/**
 * 本地开发建库工具（PostgreSQL）：目标库不存在时以 UTF8 创建；表结构与初始数据由后端启动时的 Flyway 建立。
 * 连接信息与 application-dev.yml 使用同一组环境变量（DB_HOST / DB_PORT / DB_NAME / DB_USERNAME / DB_PASSWORD）。
 * 传入参数 fix 时先强制删除整个目标库再重建，原有数据全部丢失。
 *
 * 在 IDE 中以 `com.scaffold.admin.util.DbInit` 为主类运行。
 */
object DbInit {

    private val DB_NAME = Regex("[A-Za-z0-9_]+")

    @JvmStatic
    fun main(args: Array<String>) {
        val host = env("DB_HOST", "localhost")
        val port = env("DB_PORT", "5432")
        val db = env("DB_NAME", "scaffold_system")
        require(DB_NAME.matches(db)) { "DB_NAME 只能包含字母、数字和下划线" }
        val properties = Properties().apply {
            setProperty("user", env("DB_USERNAME", "postgres"))
            setProperty("password", env("DB_PASSWORD", "postgres"))
        }

        DriverManager.getConnection("jdbc:postgresql://$host:$port/postgres", properties).use { connection ->
            connection.createStatement().use { statement ->
                if (args.firstOrNull() == "fix") {
                    println("删除并重建数据库: $db")
                    statement.execute("DROP DATABASE IF EXISTS \"$db\" WITH (FORCE)")
                }
                if (databaseExists(connection, db)) {
                    println("数据库已存在: $db")
                } else {
                    statement.execute("CREATE DATABASE \"$db\" ENCODING 'UTF8' TEMPLATE template0")
                    println("数据库已创建: $db，启动后端时自动建表并写入初始数据")
                }
            }
        }
    }

    private fun databaseExists(connection: Connection, db: String): Boolean =
        connection.prepareStatement("SELECT 1 FROM pg_database WHERE datname = ?").use { statement ->
            statement.setString(1, db)
            statement.executeQuery().use { it.next() }
        }

    private fun env(key: String, fallback: String): String = System.getenv(key)?.takeIf { it.isNotBlank() } ?: fallback
}
