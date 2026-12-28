package com.example.myfirstapp.data

import kotlinx.serialization.Serializable

@Serializable
data class AuthUser(
  val id: String,
  val email: String,
  val displayName: String,
  val role: String = "customer",
  val createdAt: String = "",
)

@Serializable
data class AuthSession(
  val user: AuthUser,
  val accessToken: String,
  val refreshToken: String,
  val accessExpiresAt: String = "",
  val refreshExpiresAt: String = "",
)
