package com.example.myfirstapp.data

import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

interface QrHistoryRepository {
  val entries: StateFlow<List<QrHistoryEntry>>

  suspend fun load()

  suspend fun add(content: String, type: QrEntryType)

  suspend fun delete(id: String)

  suspend fun clearAll()
}

private const val MAX_HISTORY_ENTRIES = 200

class FileQrHistoryRepository(
  private val storageFile: File,
  private val clockMillis: () -> Long = System::currentTimeMillis,
) : QrHistoryRepository {

  private val mutex = Mutex()
  private val json = Json {
    ignoreUnknownKeys = true
    prettyPrint = false
  }

  private val _entries = MutableStateFlow<List<QrHistoryEntry>>(emptyList())
  override val entries: StateFlow<List<QrHistoryEntry>> = _entries.asStateFlow()

  override suspend fun load() {
    withContext(Dispatchers.IO) {
      mutex.withLock {
        _entries.value = readFromDisk()
      }
    }
  }

  override suspend fun add(content: String, type: QrEntryType) {
    val normalized = content.trim()
    if (normalized.isEmpty()) return

    withContext(Dispatchers.IO) {
      mutex.withLock {
        val current = _entries.value
        val newEntry = QrHistoryEntry(
          id = UUID.randomUUID().toString(),
          content = normalized,
          type = type,
          timestampMillis = clockMillis(),
        )
        // Move duplicate (same content & type) to the top instead of creating duplicates.
        val updated = buildList {
          add(newEntry)
          addAll(current.filterNot { it.content == normalized && it.type == type })
        }.take(MAX_HISTORY_ENTRIES)

        _entries.value = updated
        writeToDisk(updated)
      }
    }
  }

  override suspend fun delete(id: String) {
    withContext(Dispatchers.IO) {
      mutex.withLock {
        val updated = _entries.value.filterNot { it.id == id }
        _entries.value = updated
        writeToDisk(updated)
      }
    }
  }

  override suspend fun clearAll() {
    withContext(Dispatchers.IO) {
      mutex.withLock {
        _entries.value = emptyList()
        if (storageFile.exists()) {
          storageFile.delete()
        }
      }
    }
  }

  private fun readFromDisk(): List<QrHistoryEntry> {
    if (!storageFile.exists()) return emptyList()
    return try {
      val raw = storageFile.readText()
      if (raw.isBlank()) emptyList() else json.decodeFromString<List<QrHistoryEntry>>(raw)
    } catch (_: Exception) {
      emptyList()
    }
  }

  private fun writeToDisk(entries: List<QrHistoryEntry>) {
    try {
      storageFile.parentFile?.mkdirs()
      val tempFile = File(storageFile.parentFile, "${storageFile.name}.tmp")
      tempFile.writeText(json.encodeToString(entries))
      if (!tempFile.renameTo(storageFile)) {
        storageFile.writeText(json.encodeToString(entries))
        tempFile.delete()
      }
    } catch (_: Exception) {
      // Non-fatal: in-memory history remains available for the current session.
    }
  }
}

class InMemoryQrHistoryRepository(
  initialEntries: List<QrHistoryEntry> = emptyList(),
  private val clockMillis: () -> Long = System::currentTimeMillis,
) : QrHistoryRepository {

  private val _entries = MutableStateFlow(initialEntries)
  override val entries: StateFlow<List<QrHistoryEntry>> = _entries.asStateFlow()

  override suspend fun load() = Unit

  override suspend fun add(content: String, type: QrEntryType) {
    val normalized = content.trim()
    if (normalized.isEmpty()) return

    val newEntry = QrHistoryEntry(
      id = UUID.randomUUID().toString(),
      content = normalized,
      type = type,
      timestampMillis = clockMillis(),
    )
    _entries.value = buildList {
      add(newEntry)
      addAll(_entries.value.filterNot { it.content == normalized && it.type == type })
    }.take(MAX_HISTORY_ENTRIES)
  }

  override suspend fun delete(id: String) {
    _entries.value = _entries.value.filterNot { it.id == id }
  }

  override suspend fun clearAll() {
    _entries.value = emptyList()
  }
}
