package org.openfilemanager.app.ui.feature.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import org.openfilemanager.app.settings.LanguageManager
import org.openfilemanager.app.R
import org.openfilemanager.app.ui.common.BrowsingOptions
import org.openfilemanager.ui.components.SingleChoiceDialog
import org.openfilemanager.app.ui.components.OfmTopBar
import org.openfilemanager.core.SortFieldCore
import androidx.compose.material3.TextButton as M3TextButton
import org.openfilemanager.ui.components.SectionHeader
import org.openfilemanager.ui.components.SettingDivider
import org.openfilemanager.ui.components.SettingNavRow
import org.openfilemanager.ui.components.SettingValueRow
import org.openfilemanager.ui.components.SortSheet
import org.openfilemanager.ui.components.SwitchRow
import org.openfilemanager.ui.theme.ThemeManager

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: org.openfilemanager.app.settings.AppSettings,
    browsing: BrowsingOptions,
    onBack: () -> Unit,
    onOpenRecoveryCenter: () -> Unit = {},
    onOpenOperationHistory: () -> Unit = {}
) {
    val context = LocalContext.current
    var showSort by remember { mutableStateOf(false) }
    var showLanguage by remember { mutableStateOf(false) }
    var showTheme by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val saveFailed by settings.saveFailed.collectAsStateWithLifecycle()
    // Observe the async-loaded settings state: the remember(...) keys below
    // re-seed the local toggles whenever a late ensureLoaded() (or a mutation)
    // publishes a new snapshot, instead of freezing the first-read value.
    val settingsState by settings.state.collectAsStateWithLifecycle()
    BackHandler(onBack = onBack)

    var hidden by remember(settingsState.showHidden) { mutableStateOf(settingsState.showHidden) }
    var grid by remember(settingsState.gridView) { mutableStateOf(settingsState.gridView) }
    var foldersFirst by remember(settingsState.foldersFirst) { mutableStateOf(settingsState.foldersFirst) }
    var sort by remember(settingsState.defaultSort) { mutableStateOf(settingsState.defaultSort) }
    val language = remember { LanguageManager.current(context) }

    val scroll = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            OfmTopBar(title = stringResource(R.string.ui_settings), onBack = onBack, scrollBehavior = scroll)
        }
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState())) {
            if (saveFailed) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp)
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Outlined.ErrorOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.ui_settings_save_failed_title),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.error
                        )
                        Text(
                            stringResource(R.string.ui_settings_save_failed_desc),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    M3TextButton(onClick = { scope.launch { settings.retryPendingWrites() } }) {
                        Text(stringResource(R.string.ui_settings_save_retry))
                    }
                }
            }
            SectionHeader(stringResource(R.string.ui_settings_browsing))
            SwitchRow(stringResource(R.string.ui_show_hidden), hidden) {
                hidden = it
                browsing.setHidden(it)
            }
            SwitchRow(stringResource(R.string.ui_settings_grid), grid) { grid = it; browsing.setGrid(it) }
            SwitchRow(stringResource(R.string.ui_folders_first), foldersFirst) {
                foldersFirst = it; settings.foldersFirst = it; browsing.reload()
            }
            SettingValueRow(
                stringResource(R.string.ui_default_sort),
                stringResource(
                    when (sort.field) {
                        SortFieldCore.NAME -> R.string.ui_sort_name
                        SortFieldCore.MODIFIED -> R.string.ui_sort_modified
                        SortFieldCore.SIZE -> R.string.ui_sort_size
                        SortFieldCore.TYPE -> R.string.ui_sort_type
                    }
                )
            ) { showSort = true }
            SettingDivider()
            SectionHeader(stringResource(R.string.ui_appearance))
            SettingValueRow(
                stringResource(R.string.ui_theme),
                stringResource(
                    when (ThemeManager.mode) {
                        ThemeManager.LIGHT -> R.string.ui_theme_light
                        ThemeManager.DARK -> R.string.ui_theme_dark
                        else -> R.string.ui_theme_system
                    }
                )
            ) { showTheme = true }
            if (ThemeManager.dynamicSupported) {
                SwitchRow(
                    stringResource(R.string.ui_dynamic_color), ThemeManager.dynamicColor,
                    supporting = stringResource(R.string.ui_dynamic_color_desc)
                ) { ThemeManager.saveDynamic(context, it) }
            }
            SettingDivider()
            SectionHeader(stringResource(R.string.ui_settings_operations))
            SwitchRow(
                stringResource(R.string.ui_settings_archive_limits), settingsState.archiveRelaxedLimits,
                supporting = stringResource(R.string.ui_settings_archive_limits_desc)
            ) { settings.archiveRelaxedLimits = it }
                SettingNavRow(
                    stringResource(R.string.ui_recovery_center),
                    supporting = stringResource(R.string.ui_recovery_center_desc),
                    onClick = onOpenRecoveryCenter
                )
                SettingNavRow(
                    stringResource(R.string.ui_op_history),
                    supporting = stringResource(R.string.ui_op_history_desc),
                    onClick = onOpenOperationHistory
                )
            SettingDivider()
            SectionHeader(stringResource(R.string.ui_language))
            SettingValueRow(
                stringResource(R.string.ui_language),
                stringResource(
                    when (language) {
                        LanguageManager.ARABIC -> R.string.ui_language_ar
                        LanguageManager.ENGLISH -> R.string.ui_language_en
                        else -> R.string.ui_language_system
                    }
                )
            ) { showLanguage = true }
            SettingDivider()
            SectionHeader(stringResource(R.string.ui_settings_about))
            Text(
                stringResource(R.string.ui_about_body), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
            )
        }
    }
    if (showTheme) SingleChoiceDialog(
        title = stringResource(R.string.ui_theme),
        options = listOf(
            ThemeManager.SYSTEM to stringResource(R.string.ui_theme_system),
            ThemeManager.LIGHT to stringResource(R.string.ui_theme_light),
            ThemeManager.DARK to stringResource(R.string.ui_theme_dark)
        ),
        selected = ThemeManager.mode,
        onDismiss = { showTheme = false },
        onPick = { ThemeManager.saveMode(context, it) }
    )
    if (showLanguage) SingleChoiceDialog(
        title = stringResource(R.string.ui_language),
        options = listOf(
            LanguageManager.SYSTEM to stringResource(R.string.ui_language_system),
            LanguageManager.ARABIC to stringResource(R.string.ui_language_ar),
            LanguageManager.ENGLISH to stringResource(R.string.ui_language_en)
        ),
        selected = language,
        onDismiss = { showLanguage = false },
        onPick = { tag ->
            if (tag != language) {
                LanguageManager.save(context, tag)
                (context as? android.app.Activity)?.recreate()
            }
        }
    )
    if (showSort) SortSheet(sort, { sort = it; browsing.setSort(it) }) { showSort = false }
}
