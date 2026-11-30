package com.yantja.app.testing

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.yantja.app.core.database.YantjaDatabase
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

fun inMemoryDatabase(): YantjaDatabase = Room
    .inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), YantjaDatabase::class.java)
    .allowMainThreadQueries()
    .build()

/** A clock tests move by hand. */
class MutableClock(var now: Instant = Instant.parse("2026-03-01T10:00:00Z")) : Clock() {
    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId): Clock = this

    override fun instant(): Instant = now

    fun advance(by: Duration) {
        now = now.plus(by)
    }
}

/** Polls [condition] in real time; for work that runs on Room's own threads or an application scope. */
suspend fun eventually(timeoutMillis: Long = 5_000, condition: suspend () -> Boolean) {
    val deadline = System.currentTimeMillis() + timeoutMillis
    while (!condition()) {
        check(System.currentTimeMillis() < deadline) { "Condition not met within $timeoutMillis ms" }
        Thread.sleep(20)
    }
}
