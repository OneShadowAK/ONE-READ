package com.oneread.database

import app.cash.sqldelight.db.SqlDriver

expect class DatabaseDriverFactory {
    fun createDriver(dbPath: String): SqlDriver
}

object DatabaseFactory {
    fun createDatabase(driver: SqlDriver): OneReadDatabase {
        return OneReadDatabase(driver)
    }
}
