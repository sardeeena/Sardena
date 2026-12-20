package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.db.*
import com.example.engine.communication.ConversationMembershipManager
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class M5CommunicationManagerTest {
    private lateinit var db: SardenaDatabase
    private lateinit var manager: ConversationMembershipManager

    @Before
    fun setup() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, SardenaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        CompanySeeder.seedIfNeeded(db, "M5 Test Company", "Technology", "Owner")
        manager = ConversationMembershipManager(db)
    }

    @After
    fun tearDown() { db.close() }

    @Test
    fun createGroup_persistsOwnerAndActiveEmployeeMembership() = runBlocking {
        val employee = db.employeeDao().getAll().first { it.seniority != "OWNER" }
        val group = manager.createGroup(
            CompanySeeder.DEFAULT_COMPANY_ID,
            "Launch Team",
            CompanySeeder.OWNER_ID,
            listOf(employee.id),
            now = 100L
        )
        val members = db.communicationDao().getActiveMembers(group.id)
        assertEquals(setOf(CompanySeeder.OWNER_ID, employee.id), members.map { it.participantId }.toSet())
        assertEquals("GROUP", group.conversationType)
    }

    @Test
    fun createGroup_rejectsSuspendedEmployee() = runBlocking {
        val employee = db.employeeDao().getAll().first { it.seniority != "OWNER" }
        db.employeeDao().update(employee.copy(status = "SUSPENDED"))
        val result = runCatching {
            manager.createGroup(
                CompanySeeder.DEFAULT_COMPANY_ID,
                "Restricted Group",
                CompanySeeder.OWNER_ID,
                listOf(employee.id)
            )
        }
        assertTrue(result.isFailure)
    }

    @Test
    fun nonOwnerCannotAddGroupParticipants() = runBlocking {
        val employees = db.employeeDao().getAll().filter { it.seniority != "OWNER" }
        val group = manager.createGroup(
            CompanySeeder.DEFAULT_COMPANY_ID,
            "Operations",
            CompanySeeder.OWNER_ID,
            listOf(employees[0].id)
        )
        val result = runCatching {
            manager.addEmployee(group.id, employees[0].id, employees[1].id)
        }
        assertTrue(result.isFailure)
    }

    @Test
    fun readStateAndReactionsArePersistentAndDeduplicated() = runBlocking {
        val employee = db.employeeDao().getAll().first { it.seniority != "OWNER" }
        val group = manager.createGroup(
            CompanySeeder.DEFAULT_COMPANY_ID,
            "Daily Standup",
            CompanySeeder.OWNER_ID,
            listOf(employee.id),
            now = 100L
        )
        val message = manager.sendOwnerMessage(group.id, "Morning update", now = 200L)
        assertEquals(1, db.communicationDao().getUnreadCount(group.id, employee.id))
        manager.react(message.id, employee.id, "👍", now = 210L)
        manager.react(message.id, employee.id, "👍", now = 211L)
        assertEquals(1, db.communicationDao().getAllReactions().size)
        manager.markRead(group.id, employee.id, now = 220L)
        assertEquals(0, db.communicationDao().getUnreadCount(group.id, employee.id))
    }

    @Test
    fun nonMemberCannotReactOrMarkConversationRead() = runBlocking {
        val employees = db.employeeDao().getAll().filter { it.seniority != "OWNER" }
        val group = manager.createGroup(
            CompanySeeder.DEFAULT_COMPANY_ID,
            "Private Team",
            CompanySeeder.OWNER_ID,
            listOf(employees[0].id)
        )
        val message = manager.sendOwnerMessage(group.id, "Restricted context")
        assertTrue(runCatching { manager.react(message.id, employees[1].id, "❤️") }.isFailure)
        assertTrue(runCatching { manager.markRead(group.id, employees[1].id) }.isFailure)
    }
}
