package com.example.ui.dialogs

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Public
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.io.HomebrewMultiSourceClient
import com.example.model.CustomHomebrewRepo
import com.example.ui.components.WiiChannelButton
import com.example.ui.components.WiiChannelOutlinedButton
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.WiiTheme
import java.util.UUID

/**
 * Fully localized dialog for managing custom HTTPS JSON Homebrew repositories
 * (reachable from both the Homebrew tab "+ Repo" button and Tools & Settings).
 */
@Composable
fun ManageCustomReposDialog(
    repos: List<CustomHomebrewRepo>,
    repoErrors: Map<String, String> = emptyMap(),
    onAddRepo: (CustomHomebrewRepo) -> Unit,
    onToggleRepoEnabled: (String, Boolean) -> Unit,
    onDeleteRepo: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val wii = WiiTheme.colors
    var nameInput by remember { mutableStateOf("") }
    var urlInput by remember { mutableStateOf("") }
    var errorResId by remember { mutableStateOf<Int?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = wii.tileSurface,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Public,
                    contentDescription = null,
                    tint = wii.accentCyan,
                    modifier = Modifier.size(22.dp)
                )
                Text(
                    text = stringResource(R.string.homebrew_repos_dialog_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = stringResource(R.string.homebrew_repos_dialog_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                OutlinedTextField(
                    value = nameInput,
                    onValueChange = {
                        nameInput = it
                        errorResId = null
                    },
                    label = { Text(stringResource(R.string.homebrew_repos_name_label)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("custom_repo_name_input")
                )

                OutlinedTextField(
                    value = urlInput,
                    onValueChange = {
                        urlInput = it
                        errorResId = null
                    },
                    label = { Text(stringResource(R.string.homebrew_repos_url_label)) },
                    placeholder = { Text("https://example.org/repo.json", fontFamily = MonoFontFamily) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("custom_repo_url_input")
                )

                errorResId?.let { resId ->
                    Text(
                        text = stringResource(resId),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                WiiChannelButton(
                    onClick = {
                        val cleanName = nameInput.trim()
                        val cleanUrl = urlInput.trim()
                        when {
                            cleanName.isEmpty() -> errorResId = R.string.homebrew_repos_error_name
                            !HomebrewMultiSourceClient.isValidHttpsRepoUrl(cleanUrl) ->
                                errorResId = R.string.homebrew_repos_error_https
                            else -> {
                                onAddRepo(
                                    CustomHomebrewRepo(
                                        id = "repo_${UUID.randomUUID().toString().take(8)}",
                                        name = cleanName,
                                        url = cleanUrl,
                                        enabled = true
                                    )
                                )
                                nameInput = ""
                                urlInput = ""
                                errorResId = null
                            }
                        }
                    },
                    accented = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("custom_repo_add_button")
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.homebrew_repos_add_btn))
                }

                Spacer(Modifier.height(2.dp))

                if (repos.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = wii.tileSurfaceElevated,
                        border = BorderStroke(1.dp, wii.tileBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = stringResource(R.string.homebrew_repos_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                } else {
                    repos.forEach { repo ->
                        val repoError = repoErrors[repo.id]
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = wii.tileSurfaceElevated,
                            border = BorderStroke(
                                1.dp,
                                if (repoError != null) {
                                    MaterialTheme.colorScheme.error.copy(alpha = 0.6f)
                                } else {
                                    wii.tileBorder
                                }
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = repo.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = repo.url,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = MonoFontFamily,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Spacer(Modifier.width(6.dp))
                                    Switch(
                                        checked = repo.enabled,
                                        onCheckedChange = { onToggleRepoEnabled(repo.id, it) }
                                    )
                                    IconButton(
                                        onClick = { onDeleteRepo(repo.id) },
                                        modifier = Modifier.testTag("delete_custom_repo_${repo.id}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.DeleteOutline,
                                            contentDescription = stringResource(R.string.action_delete),
                                            tint = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }
                                if (repoError != null) {
                                    Text(
                                        text = stringResource(
                                            R.string.homebrew_custom_repo_error,
                                            repo.name,
                                            repoError
                                        ),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            WiiChannelOutlinedButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("custom_repos_close_button")
            ) {
                Text(stringResource(R.string.action_close))
            }
        }
    )
}
