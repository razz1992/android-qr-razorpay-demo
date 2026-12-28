package com.example.myfirstapp.ui.shop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp

@Composable
fun AuthCard(
  isLoading: Boolean,
  errorMessage: String?,
  onLogin: (email: String, password: String) -> Unit,
  onRegister: (email: String, displayName: String, password: String) -> Unit,
  onClearError: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var isRegisterMode by remember { mutableStateOf(false) }
  var displayName by remember { mutableStateOf("") }
  var email by remember { mutableStateOf("") }
  var password by remember { mutableStateOf("") }
  var showPassword by remember { mutableStateOf(false) }
  var localError by remember { mutableStateOf<String?>(null) }

  Card(
    modifier = modifier.fillMaxWidth(),
    colors = CardDefaults.cardColors(
      containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ),
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Text(
        text = if (isRegisterMode) "Create Shop Account" else "Sign in to Shop",
        style = MaterialTheme.typography.titleMedium,
      )
      Text(
        text = "Scan, Generate, and History work offline without login. Sign in to create orders and view your payment status.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )

      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
          selected = !isRegisterMode,
          onClick = {
            isRegisterMode = false
            localError = null
            onClearError()
          },
          label = { Text("Sign In") },
        )
        FilterChip(
          selected = isRegisterMode,
          onClick = {
            isRegisterMode = true
            localError = null
            onClearError()
          },
          label = { Text("Create Account") },
        )
      }

      if (isRegisterMode) {
        OutlinedTextField(
          value = displayName,
          onValueChange = {
            displayName = it
            localError = null
          },
          label = { Text("Name") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
      }

      OutlinedTextField(
        value = email,
        onValueChange = {
          email = it
          localError = null
          onClearError()
        },
        label = { Text("Email") },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
      )

      OutlinedTextField(
        value = password,
        onValueChange = {
          password = it
          localError = null
          onClearError()
        },
        label = { Text("Password") },
        singleLine = true,
        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        trailingIcon = {
          TextButton(onClick = { showPassword = !showPassword }) {
            Text(if (showPassword) "Hide" else "Show")
          }
        },
        modifier = Modifier.fillMaxWidth(),
      )

      val shownError = localError ?: errorMessage
      if (!shownError.isNullOrBlank()) {
        Text(
          text = shownError,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.error,
        )
      }

      Button(
        onClick = {
          val trimmedEmail = email.trim()
          when {
            isRegisterMode && displayName.trim().isEmpty() ->
              localError = "Enter your name."
            trimmedEmail.isEmpty() || !trimmedEmail.contains("@") ->
              localError = "Enter a valid email address."
            password.length < 8 ->
              localError = "Password must be at least 8 characters."
            isRegisterMode ->
              onRegister(trimmedEmail, displayName.trim(), password)
            else ->
              onLogin(trimmedEmail, password)
          }
        },
        enabled = !isLoading,
        modifier = Modifier.fillMaxWidth(),
      ) {
        if (isLoading) {
          CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
          Spacer(modifier = Modifier.width(8.dp))
        }
        Text(if (isRegisterMode) "Create Account" else "Sign In")
      }
    }
  }
}
