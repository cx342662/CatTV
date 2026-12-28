package com.github.avbox.osc.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalRatingKeyTest {
    private var shared: String? = "previous"
    private var local: String? = null
    private var writes = 0
    private var unavailable = false
    private var allowSave = true

    private val store = LocalRatingKey(
        legacy = { shared },
        removeLegacy = { shared = null },
        local = { check(!unavailable); local },
        save = {
            writes++
            if (allowSave) local = it
            allowSave
        },
    )

    @Test fun existingValueMigratesOnceAndCanBeReplacedOrCleared() {
        assertEquals(shared, store.read())
        assertNull(shared)
        assertEquals("previous", local)
        assertEquals("previous", store.read())
        assertEquals(1, writes)
        assertTrue(store.write("edited"))
        assertEquals("edited", local)
        assertNull(shared)
        assertTrue(store.write(null))
        assertNull(store.read())
        assertNull(shared)
    }

    @Test fun missingValueNeverStartsMigration() {
        shared = null
        assertNull(store.read())
        assertEquals(0, writes)
    }

    @Test fun failedReadOrWriteLeavesLegacyUsableAndRetries() {
        unavailable = true
        assertEquals("previous", store.read())
        unavailable = false
        allowSave = false
        assertEquals("previous", store.read())
        assertEquals("previous", shared)
        assertFalse(store.write("edited"))
        assertEquals("previous", shared)
        allowSave = true
        assertEquals("previous", store.read())
        assertNull(shared)
    }

    @Test fun incompleteWriteDoesNotRemoveLegacy() {
        val partial = LocalRatingKey({ shared }, { shared = null }, { null }, { true })
        assertEquals("previous", partial.read())
        assertEquals("previous", shared)
    }

    @Test fun restoredBackupCannotReplaceOrReviveLocalValue() {
        local = "current"
        assertEquals("current", store.read())
        assertNull(shared)
        assertTrue(store.write(""))
        shared = "old"
        assertEquals("", store.read())
        assertNull(shared)
    }
}
