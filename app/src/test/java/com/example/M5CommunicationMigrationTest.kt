package com.example

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.db.SardenaDatabase
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class M5CommunicationMigrationTest {

    @Test
    fun migration4To5_preservesMessagesAndBackfillsDirectAndAllMembership() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "sardena_migration_4_5_test.db"
        context.deleteDatabase(name)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(name)
                .callback(object : SupportSQLiteOpenHelper.Callback(4) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE conversations (id TEXT NOT NULL PRIMARY KEY, companyId TEXT NOT NULL, participantIdsCsv TEXT NOT NULL, lastMessageAt INTEGER NOT NULL)")
                        db.execSQL("CREATE TABLE employees (id TEXT NOT NULL PRIMARY KEY, companyId TEXT NOT NULL, status TEXT NOT NULL)")
                        db.execSQL("CREATE TABLE messages (id TEXT NOT NULL PRIMARY KEY, body TEXT NOT NULL)")
                        db.execSQL("INSERT INTO employees VALUES ('emp-active-1','company-1','ACTIVE')")
                        db.execSQL("INSERT INTO employees VALUES ('emp-active-2','company-1','ACTIVE')")
                        db.execSQL("INSERT INTO employees VALUES ('emp-suspended','company-1','SUSPENDED')")
                        db.execSQL("INSERT INTO conversations VALUES ('direct-1','company-1','owner-human-primary,emp-active-1',100)")
                        db.execSQL("INSERT INTO conversations VALUES ('announcements','company-1','ALL',200)")
                        db.execSQL("INSERT INTO messages VALUES ('legacy-message','Preserve this message')")
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                }).build()
        )
        val raw = helper.writableDatabase
        SardenaDatabase.MIGRATION_4_5.migrate(raw)

        raw.query("SELECT COUNT(*) FROM conversation_members WHERE conversationId='direct-1'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(2, c.getInt(0))
        }
        raw.query("SELECT COUNT(*) FROM conversation_members WHERE conversationId='announcements'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(3, c.getInt(0))
        }
        raw.query("SELECT COUNT(*) FROM conversation_members WHERE conversationId='announcements' AND participantId='emp-suspended'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(0, c.getInt(0))
        }
        raw.query("SELECT body, isPinned, mentionedParticipantIdsCsv FROM messages WHERE id='legacy-message'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("Preserve this message", c.getString(0))
            assertEquals(0, c.getInt(1))
            assertEquals("", c.getString(2))
        }

        helper.close()
        context.deleteDatabase(name)
    }
}
