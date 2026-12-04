package com.example

import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.data.local.BizChefsDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DatabaseRuntimeInstrumentedTest {

    @Test
    fun runtimeIntegrityCallbackInstallsAndEnforcesGuardsOnAndroidSqlite() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(
            context,
            BizChefsDatabase::class.java
        )
            .allowMainThreadQueries()
            .addCallback(BizChefsDatabase.INTEGRITY_CALLBACK)
            .build()

        try {
            val sql = database.openHelper.writableDatabase
            val triggerNames = mutableSetOf<String>()
            sql.query("SELECT name FROM sqlite_master WHERE type = 'trigger'").use { cursor ->
                while (cursor.moveToNext()) triggerNames += cursor.getString(0)
            }

            assertTrue(triggerNames.contains("trg_businesses_supported_currency_insert"))
            assertTrue(triggerNames.contains("trg_financial_records_append_only_update"))
            assertTrue(triggerNames.contains("trg_audit_events_append_only_delete"))

            sql.query("PRAGMA foreign_keys").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(1, cursor.getInt(0))
            }

            sql.execSQL(
                "INSERT INTO owner_workspaces(ownerId, ownerName, createdAt, updatedAt) " +
                    "VALUES('owner_android', 'Android Test Owner', 1, 1)"
            )

            assertSqlConstraint {
                sql.execSQL(
                    "INSERT INTO businesses(id, ownerId, name, industry, currency, description, active, createdAt) " +
                        "VALUES('business_invalid', 'owner_android', 'Invalid', 'Test', 'CAD', '', 1, 1)"
                )
            }

            sql.execSQL(
                "INSERT INTO businesses(id, ownerId, name, industry, currency, description, active, createdAt) " +
                    "VALUES('business_valid', 'owner_android', 'Valid', 'Test', 'EGP', '', 1, 1)"
            )
            sql.execSQL(
                "INSERT INTO financial_records(id, businessId, entryType, title, amountCents, currency, verifiedSource, recordedAt) " +
                    "VALUES('ledger_android', 'business_valid', 'REVENUE', 'Test revenue', 100, 'EGP', 'instrumented test', 1)"
            )

            assertSqlConstraint {
                sql.execSQL("UPDATE financial_records SET title = 'tampered' WHERE id = 'ledger_android'")
            }
            assertSqlConstraint {
                sql.execSQL("DELETE FROM financial_records WHERE id = 'ledger_android'")
            }

            sql.query("SELECT title FROM financial_records WHERE id = 'ledger_android'").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("Test revenue", cursor.getString(0))
            }
        } finally {
            database.close()
        }
    }

    @Test
    fun mainActivityLaunchesSuccessfullyInAndroidRuntime() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                assertFalse(activity.isFinishing)
                assertFalse(activity.isDestroyed)
            }
        }
    }

    private fun assertSqlConstraint(block: () -> Unit) {
        try {
            block()
            fail("Expected SQLite integrity guard to reject the operation.")
        } catch (_: SQLiteConstraintException) {
            // Expected: the database-level invariant rejected the write.
        }
    }
}
