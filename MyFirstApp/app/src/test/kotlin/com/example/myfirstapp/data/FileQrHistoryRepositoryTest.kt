package com.example.myfirstapp.data

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FileQrHistoryRepositoryTest {

  @Test
  fun add_persistsAndLoadsAcrossInstances() = runTest {
    val tempDir = Files.createTempDirectory("qr_history_test").toFile()
    val storageFile = File(tempDir, "qr_history.json")
    try {
      var time = 1000L
      val repo = FileQrHistoryRepository(storageFile, clockMillis = { time++ })
      repo.load()

      repo.add("https://example.com", QrEntryType.SCANNED)
      repo.add("Hello QR", QrEntryType.GENERATED)

      assertEquals(2, repo.entries.value.size)
      assertEquals("Hello QR", repo.entries.value[0].content)
      assertEquals(QrEntryType.GENERATED, repo.entries.value[0].type)

      // Reload from disk in a fresh repository instance.
      val reloaded = FileQrHistoryRepository(storageFile)
      reloaded.load()
      assertEquals(2, reloaded.entries.value.size)
      assertEquals("https://example.com", reloaded.entries.value[1].content)
    } finally {
      tempDir.deleteRecursively()
    }
  }

  @Test
  fun add_deduplicatesMatchingContentAndTypeAndMovesToTop() = runTest {
    val tempDir = Files.createTempDirectory("qr_history_dedup").toFile()
    val storageFile = File(tempDir, "qr_history.json")
    try {
      var time = 100L
      val repo = FileQrHistoryRepository(storageFile, clockMillis = { time++ })
      repo.add("alpha", QrEntryType.SCANNED)
      repo.add("beta", QrEntryType.SCANNED)
      repo.add("alpha", QrEntryType.SCANNED)

      assertEquals(2, repo.entries.value.size)
      assertEquals("alpha", repo.entries.value[0].content)
      assertEquals("beta", repo.entries.value[1].content)

      // Same content with a different type stays separate.
      repo.add("alpha", QrEntryType.GENERATED)
      assertEquals(3, repo.entries.value.size)
    } finally {
      tempDir.deleteRecursively()
    }
  }

  @Test
  fun delete_andClearAll_updateStorage() = runTest {
    val tempDir = Files.createTempDirectory("qr_history_clear").toFile()
    val storageFile = File(tempDir, "qr_history.json")
    try {
      val repo = FileQrHistoryRepository(storageFile)
      repo.add("one", QrEntryType.SCANNED)
      repo.add("two", QrEntryType.GENERATED)

      val idToRemove = repo.entries.value.first().id
      repo.delete(idToRemove)
      assertEquals(1, repo.entries.value.size)
      assertEquals("one", repo.entries.value.first().content)

      repo.clearAll()
      assertTrue(repo.entries.value.isEmpty())
    } finally {
      tempDir.deleteRecursively()
    }
  }
}
