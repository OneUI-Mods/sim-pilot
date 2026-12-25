package dev.simpilot

import android.content.ClipData
import android.content.ClipboardManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.widget.doAfterTextChanged
import java.io.IOException

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LicenseScreen(
    modifier: Modifier,
    selectedId: String?,
    onSelect: (String) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val catalogScroll = rememberScrollState()
    var query by rememberSaveable { mutableStateOf("") }
    val selected = licenseEntries.find { it.id == selectedId }
    val body =
        remember(selected) {
            selected?.let {
                try {
                    context.assets.open("licenses/${it.asset}").bufferedReader().use { reader ->
                        reader.readText()
                    }
                } catch (_: IOException) {
                    null
                }
            }
        }
    Box(
        modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(Modifier.widthIn(max = 704.dp).fillMaxWidth().padding(bottom = 100.dp)) {
            TopAppBar(
                windowInsets = WindowInsets(0, 0, 0, 0),
                title = {
                    Text(
                        selected?.title ?: stringResource(R.string.catalog_title),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowBack,
                            stringResource(R.string.catalog_back),
                        )
                    }
                },
                actions = {
                    if (selected != null && body != null) {
                        IconButton(
                            onClick = {
                                context.getSystemService(ClipboardManager::class.java)?.let {
                                    it.setPrimaryClip(ClipData.newPlainText(selected.title, body))
                                    Toast.makeText(
                                            context,
                                            R.string.catalog_copied,
                                            Toast.LENGTH_SHORT,
                                        )
                                        .show()
                                }
                            },
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_content_copy),
                                stringResource(android.R.string.copy),
                            )
                        }
                    }
                },
            )
            if (selected == null) {
                LicenseList(query, { query = it }, catalogScroll) {
                    focus.clearFocus()
                    onSelect(it)
                }
            } else {
                LicenseReader(selected, body)
            }
        }
    }
}

@Composable
private fun LicenseList(
    query: String,
    onQueryChange: (String) -> Unit,
    scroll: ScrollState,
    onSelect: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val visible = licenseEntries.filter { it.matches(query) }
    Column(
        Modifier.verticalScroll(scroll).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            stringResource(R.string.catalog_summary, licenseEntries.size),
            color = colors.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
        if (licenseEntries.size >= 4) {
            val changeQuery by rememberUpdatedState(onQueryChange)
            val hint = stringResource(R.string.catalog_search)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(28.dp),
                color = colors.surfaceContainerHigh,
            ) {
                Row(
                    Modifier.heightIn(min = 56.dp).padding(start = 16.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.Search, null, tint = colors.onSurfaceVariant)
                    AndroidView(
                        modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                        factory = { context ->
                            EditText(context).apply {
                                background = null
                                setPadding(0, 0, 0, 0)
                                setSingleLine(true)
                                imeOptions = EditorInfo.IME_ACTION_SEARCH
                                textSize = 16f
                                doAfterTextChanged { changeQuery(it?.toString().orEmpty()) }
                            }
                        },
                        update = { input ->
                            input.hint = hint
                            input.setTextColor(colors.onSurface.toArgb())
                            input.setHintTextColor(colors.onSurfaceVariant.toArgb())
                            if (input.text.toString() != query) {
                                input.setText(query)
                                input.setSelection(query.length)
                            }
                        },
                    )
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { onQueryChange("") }) {
                            Icon(Icons.Rounded.Clear, stringResource(R.string.catalog_clear))
                        }
                    }
                }
            }
        }
        if (visible.isEmpty()) {
            Box(
                Modifier.fillMaxWidth().padding(vertical = 48.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(stringResource(R.string.catalog_empty), color = colors.onSurfaceVariant)
            }
        }
        for ((isApp, items) in visible.groupBy { it.isApp }) {
            Text(
                stringResource(if (isApp) R.string.catalog_app else R.string.catalog_libraries),
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleSmall,
                color = colors.primary,
            )
            Surface(shape = RoundedCornerShape(20.dp), color = colors.surfaceContainerLow) {
                Column {
                    items.forEachIndexed { index, entry ->
                        if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                        Row(
                            Modifier.fillMaxWidth()
                                .heightIn(min = 64.dp)
                                .clickable { onSelect(entry.id) }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(
                                Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    entry.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = colors.onSurface,
                                )
                                LicenseBadge(entry, false)
                            }
                            Icon(
                                painterResource(R.drawable.ic_chevron_right),
                                null,
                                Modifier.size(20.dp),
                                tint = colors.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
        Text(
            stringResource(R.string.catalog_source),
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )
    }
}

@Composable
private fun LicenseBadge(entry: LicenseEntry, detail: Boolean) {
    val colors = MaterialTheme.colorScheme
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = if (detail) colors.primaryContainer else colors.secondaryContainer,
            contentColor = if (detail) colors.onPrimaryContainer else colors.onSecondaryContainer,
        ) {
            Text(
                if (entry.isApp) stringResource(R.string.catalog_rights) else entry.license,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                style = MaterialTheme.typography.labelSmall,
            )
        }
        if (entry.version.isNotBlank()) {
            Text(
                entry.version,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun LicenseReader(entry: LicenseEntry, body: String?) {
    val colors = MaterialTheme.colorScheme
    val handler = LocalUriHandler.current
    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Surface(shape = RoundedCornerShape(20.dp), color = colors.surfaceContainerLow) {
            Column(
                Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    entry.title,
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.onSurface,
                )
                LicenseBadge(entry, true)
                if (!entry.isApp)
                    Text(
                        entry.id,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                Text(entry.copyright, style = MaterialTheme.typography.bodyMedium)
                if (entry.id == "app.netmonster:core") {
                    Text(
                        stringResource(R.string.catalog_usage),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                entry.project?.let { url ->
                    TextButton(onClick = { handler.openUri(url) }) {
                        Text(stringResource(R.string.catalog_project))
                    }
                }
            }
        }
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = colors.surfaceContainerLowest,
            border = BorderStroke(1.dp, colors.outlineVariant),
        ) {
            SelectionContainer {
                Text(
                    body ?: stringResource(R.string.catalog_error),
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    color = colors.onSurface,
                )
            }
        }
    }
}
