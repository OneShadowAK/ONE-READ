package com.oneread.database

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import java.io.File
import java.util.Properties

actual class DatabaseDriverFactory {
    actual fun createDriver(dbPath: String): SqlDriver {
        val dbFile = File(dbPath)
        dbFile.parentFile?.mkdirs()
        val exists = dbFile.exists() && dbFile.length() > 0L
        val properties = Properties().apply {
            put("foreign_keys", "true")
            put("journal_mode", "WAL")
        }
        val driver = JdbcSqliteDriver("jdbc:sqlite:${dbFile.absolutePath}", properties)
        val targetVersion = OneReadDatabase.Schema.version
        if (!exists) {
            OneReadDatabase.Schema.create(driver)
            driver.execute(null, "PRAGMA user_version = $targetVersion", 0)
        } else {
            migrateIfNeeded(driver, targetVersion)
        }
        return driver
    }

    private fun migrateIfNeeded(driver: JdbcSqliteDriver, targetVersion: Long) {
        val versionCursor = driver.executeQuery(
            identifier = null,
            sql = "PRAGMA user_version",
            mapper = { cursor ->
                val v = if (cursor.next().value) cursor.getLong(0) ?: 0L else 0L
                QueryResult.Value(v)
            },
            parameters = 0
        )
        var currentVersion = versionCursor.value
        if (currentVersion == 0L) {
            val hasV6Column = driver.executeQuery(
                identifier = null,
                sql = "SELECT 1 FROM pragma_table_info('SpeechSettings') WHERE name='speech_provider'",
                mapper = { cursor -> QueryResult.Value(cursor.next().value) },
                parameters = 0
            ).value
            val hasV5Column = driver.executeQuery(
                identifier = null,
                sql = "SELECT 1 FROM pragma_table_info('SpeechSettings') WHERE name='continuous_narration_mode'",
                mapper = { cursor -> QueryResult.Value(cursor.next().value) },
                parameters = 0
            ).value
            val hasV4Column = driver.executeQuery(
                identifier = null,
                sql = "SELECT 1 FROM pragma_table_info('ReadingSettings') WHERE name='preload_next_sentence'",
                mapper = { cursor -> QueryResult.Value(cursor.next().value) },
                parameters = 0
            ).value
            val hasV3Column = driver.executeQuery(
                identifier = null,
                sql = "SELECT 1 FROM pragma_table_info('SpeechSettings') WHERE name='highlight_sentence_enabled'",
                mapper = { cursor -> QueryResult.Value(cursor.next().value) },
                parameters = 0
            ).value
            val hasV2Table = driver.executeQuery(
                identifier = null,
                sql = "SELECT name FROM sqlite_master WHERE type='table' AND name='SpeechSettings'",
                mapper = { cursor -> QueryResult.Value(cursor.next().value) },
                parameters = 0
            ).value
            currentVersion = when {
                hasV6Column -> 6L
                hasV5Column -> 5L
                hasV4Column -> 4L
                hasV3Column -> 3L
                hasV2Table -> 2L
                else -> 1L
            }
        }
        if (currentVersion < targetVersion) {
            OneReadDatabase.Schema.migrate(driver, currentVersion, targetVersion)
        }
        driver.execute(null, "PRAGMA user_version = $targetVersion", 0)
    }
}
