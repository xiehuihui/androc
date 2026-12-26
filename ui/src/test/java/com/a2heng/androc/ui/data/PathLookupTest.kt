package com.a2heng.androc.ui.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class PathLookupTest {
    @Test fun oneListingFor198NamesAndAliases() = runBlocking {
        val lookup = PathLookup()
        val paths = (1..198).map { "/usr/bin/tool$it" }
        val calls = mutableListOf<String>()
        val alias = "/usr/./bin/tool1"
        val result = lookup.lookup(paths + alias + "/usr/bin/absent", ::collapseFsPath) { dir ->
            calls.add(dir)
            paths.map { FsEntry(it, "file") }
        }
        assertEquals(listOf("/usr/bin"), calls)
        assertEquals((paths + alias).toSet(), result.keys)
        assertEquals(result[paths.first()], result[alias])
        assertFalse(result.getValue(alias).isDirectory)
    }

    @Test fun rootsDirectoriesTtlAndInvalidation() = runBlocking {
        var time = 0L
        val lookup = PathLookup { time }
        val calls = mutableListOf<String>()
        val paths = listOf("/", "C:/", "C:/dir", "/miss")
        suspend fun checkPaths() = lookup.lookup(paths, ::collapseFsPath) {
            calls.add(it)
            listOf(FsEntry("C:\\dir/", "directory"))
        }
        val found = checkPaths()
        assertTrue(found.values.all { it.isDirectory })
        assertEquals(paths.take(3).toSet(), found.keys)
        assertEquals("/", checkPaths()["/"]?.path)
        time = 5_001
        checkPaths()
        assertEquals(listOf("C:/", "/", "/"), calls)
        time = 60_001
        checkPaths()
        assertEquals(5, calls.size)
        lookup.invalidate()
        checkPaths()
        assertEquals(7, calls.size)
    }

    @Test fun failureDoesNotPoisonOtherDirectoriesOrLaterQueries() = runBlocking {
        val lookup = PathLookup()
        val paths = listOf("/a/x", "/b/y")
        val result = lookup.lookup(paths, { it }) {
            if (it == "/a") throw IOException()
            listOf(FsEntry("y", "file"))
        }
        assertEquals(setOf("/b/y"), result.keys)
        val retried = lookup.lookup(paths, { it }) { listOf(FsEntry("x", "file")) }
        assertEquals(paths.toSet(), retried.keys)
    }

    @Test fun staleAndCancelledLookupsCannotPopulateCache() = runBlocking {
        val lookup = PathLookup()
        val paths = listOf("/a")
        assertTrue(lookup.lookup(paths, { it }) {
            lookup.invalidate()
            listOf(FsEntry("/a", "file"))
        }.isEmpty())
        val cancelled = runCatching { lookup.lookup(paths, { it }) { throw CancellationException() } }
        assertTrue(cancelled.exceptionOrNull() is CancellationException)
    }
}
