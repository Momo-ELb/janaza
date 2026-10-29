package be.mazipro.janaza.shared.di

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import be.mazipro.janaza.shared.db.JanazaDatabase
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.Module
import org.koin.dsl.module

actual fun platformModule(): Module =
    module {
        single<SqlDriver> { AndroidSqliteDriver(JanazaDatabase.Schema, androidContext(), DATABASE_NAME) }
        single<HttpClientEngine> { OkHttp.create() }
    }
