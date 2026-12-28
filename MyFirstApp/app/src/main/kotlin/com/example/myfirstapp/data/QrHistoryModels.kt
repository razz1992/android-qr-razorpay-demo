package com.example.myfirstapp.data

import kotlinx.serialization.Serializable

@Serializable
enum class QrEntryType {
  SCANNED,
  GENERATED,
}

@Serializable
data class QrHistoryEntry(
  val id: String,
  val content: String,
  val type: QrEntryType,
  val timestampMillis: Long,
)
