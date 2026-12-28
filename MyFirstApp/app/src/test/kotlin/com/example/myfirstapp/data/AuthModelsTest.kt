package com.example.myfirstapp.data

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class AuthModelsTest {

  private val json = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
  }

  @Test
  fun parseAuthSession_matchesBackendShape() {
    val raw = """
      {
        "user": {
          "id": "usr_abc123",
          "email": "alice@example.com",
          "displayName": "Alice",
          "role": "customer",
          "createdAt": "2026-12-26T10:00:00.000Z"
        },
        "sessionId": "ses_xyz",
        "accessToken": "acc_token_value",
        "refreshToken": "ref_token_value",
        "accessExpiresAt": "2026-12-26T10:15:00.000Z",
        "refreshExpiresAt": "2027-01-25T10:00:00.000Z"
      }
    """.trimIndent()

    val session = json.decodeFromString<AuthSession>(raw)
    assertEquals("usr_abc123", session.user.id)
    assertEquals("customer", session.user.role)
    assertEquals("acc_token_value", session.accessToken)
    assertEquals("ref_token_value", session.refreshToken)
  }

  @Test
  fun inMemoryTokenStore_savesAndClears() {
    val store = InMemoryTokenStore()
    val session = AuthSession(
      user = AuthUser("usr_1", "a@b.com", "A", "admin"),
      accessToken = "acc",
      refreshToken = "ref",
    )
    store.save(session)
    assertEquals(session, store.load())
    store.clear()
    assertEquals(null, store.load())
  }
}
