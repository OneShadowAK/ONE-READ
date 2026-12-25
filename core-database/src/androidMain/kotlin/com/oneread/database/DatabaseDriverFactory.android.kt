package com.oneread.database

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import java.io.File

actual class DatabaseDriverFactory(
    private val context: Context
) {
    actual fun createDriver(dbPath: String): SqlDriver {
        val dbName = File(dbPath).name.ifBlank { "one-read.db" }
        return AndroidSqliteDriver(
            schema = OneReadDatabase.Schema,
            context = context,
            name = dbName,
            callback = object : AndroidSqliteDriver.Callback(OneReadDatabase.Schema) {
                override fun onConfigure(db: SupportSQLiteDatabase) {
                    super.onConfigure(db)
                    db.setForeignKeyConstraintsEnabled(true)
                    db.enableWriteAheadLogging()
                }
            }
        )
    }
}
