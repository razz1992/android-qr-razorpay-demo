package com.example.myfirstapp.ui.qr

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.myfirstapp.R
import com.example.myfirstapp.data.QrEntryType
import com.example.myfirstapp.data.QrHistoryEntry
import com.example.myfirstapp.qr.QrImageActions
import java.text.DateFormat
import java.util.Date

@Composable
fun HistoryTab(
  entries: List<QrHistoryEntry>,
  activeFilter: HistoryFilter,
  onFilterChange: (HistoryFilter) -> Unit,
  onShowAsQr: (String) -> Unit,
  onDelete: (String) -> Unit,
  onMessage: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val dateFormatter = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }

  val filtered = remember(entries, activeFilter) {
    when (activeFilter) {
      HistoryFilter.ALL -> entries
      HistoryFilter.SCANNED -> entries.filter { it.type == QrEntryType.SCANNED }
      HistoryFilter.GENERATED -> entries.filter { it.type == QrEntryType.GENERATED }
    }
  }

  Column(modifier = modifier.fillMaxSize()) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp, vertical = 8.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      HistoryFilter.entries.forEach { filter ->
        FilterChip(
          selected = activeFilter == filter,
          onClick = { onFilterChange(filter) },
          label = { Text(filter.label) },
        )
      }
    }

    if (filtered.isEmpty()) {
      Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
      ) {
        Column(
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(8.dp),
          modifier = Modifier.padding(24.dp),
        ) {
          Icon(
            painter = painterResource(R.drawable.ic_history),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
            modifier = Modifier.size(48.dp),
          )
          Text(
            text = when (activeFilter) {
              HistoryFilter.ALL -> "No QR history yet"
              HistoryFilter.SCANNED -> "No scanned QR codes yet"
              HistoryFilter.GENERATED -> "No generated QR codes yet"
            },
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Text(
            text = "Scanned and generated QR codes are saved locally on this phone.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    } else {
      LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        items(items = filtered, key = { it.id }) { entry ->
          HistoryEntryCard(
            entry = entry,
            formattedTime = dateFormatter.format(Date(entry.timestampMillis)),
            onCopy = {
              QrImageActions.copyToClipboard(context, entry.content)
              onMessage("Copied to clipboard")
            },
            onShowAsQr = { onShowAsQr(entry.content) },
            onDelete = { onDelete(entry.id) },
          )
        }
      }
    }
  }
}

@Composable
private fun HistoryEntryCard(
  entry: QrHistoryEntry,
  formattedTime: String,
  onCopy: () -> Unit,
  onShowAsQr: () -> Unit,
  onDelete: () -> Unit,
) {
  val isScanned = entry.type == QrEntryType.SCANNED
  val badgeContainer = if (isScanned) {
    MaterialTheme.colorScheme.primaryContainer
  } else {
    MaterialTheme.colorScheme.tertiaryContainer
  }
  val badgeContent = if (isScanned) {
    MaterialTheme.colorScheme.onPrimaryContainer
  } else {
    MaterialTheme.colorScheme.onTertiaryContainer
  }

  Card(
    modifier = Modifier.fillMaxWidth(),
    colors = CardDefaults.cardColors(
      containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ),
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 8.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(end = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Surface(
          color = badgeContainer,
          contentColor = badgeContent,
          shape = MaterialTheme.shapes.small,
        ) {
          Text(
            text = if (isScanned) "Scanned" else "Generated",
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
          )
        }
        Text(
          text = formattedTime,
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }

      Text(
        text = entry.content,
        style = MaterialTheme.typography.bodyLarge,
        maxLines = 3,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(end = 8.dp),
      )

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
      ) {
        IconButton(onClick = onCopy) {
          Icon(
            painter = painterResource(R.drawable.ic_copy),
            contentDescription = "Copy text",
            modifier = Modifier.size(20.dp),
          )
        }
        IconButton(onClick = onShowAsQr) {
          Icon(
            painter = painterResource(R.drawable.ic_qr_code),
            contentDescription = "Show as QR code",
            modifier = Modifier.size(20.dp),
          )
        }
        IconButton(onClick = onDelete) {
          Icon(
            painter = painterResource(R.drawable.ic_delete),
            contentDescription = "Delete entry",
            tint = MaterialTheme.colorScheme.error,
            modifier = Modifier.size(20.dp),
          )
        }
      }
    }
  }
}
