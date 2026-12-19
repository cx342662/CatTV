package com.github.avbox.osc.ui.page

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.R
import com.github.avbox.osc.ui.components.SettingsCard
import com.github.avbox.osc.ui.components.SettingsCardPosition
import com.github.avbox.osc.ui.components.SettingsGroup
import com.github.avbox.osc.ui.components.SettingsOptionMenuRow
import com.github.avbox.osc.ui.components.SettingsSwitchRow
import com.github.avbox.osc.ui.components.SettingsTestButton
import com.github.avbox.osc.ui.components.SettingsTextFieldRow

private val SectionSpacing = 28.dp

private val CardContentPadding = 20.dp

private val FieldVerticalPadding = 4.dp

private val TestButtonSpacing = 12.dp

@Composable
fun ConfigTmdbScreen(
    state: ConfigTmdbState,
    actions: ConfigTmdbActions,
    testing: TmdbTest,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(top = 24.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(SectionSpacing),
    ) {
        SettingsGroup(title = null) {
            SettingsCard(SettingsCardPosition.FIRST) {
                SettingsSwitchRow(
                    title = stringResource(R.string.tmdb_enable),
                    leadingIconRes = if (state.enabled) {
                        R.drawable.ic_config_tmdb_on
                    } else {
                        R.drawable.ic_config_tmdb_off
                    },
                    checked = state.enabled,
                    onCheckedChange = actions.setEnabled,
                )
            }
            SettingsCard(SettingsCardPosition.LAST) {
                SettingsOptionMenuRow(
                    title = stringResource(R.string.tmdb_poster_style),
                    leadingIconRes = R.drawable.ic_config_poster_style,
                    valueText = stringResource(state.posterStyle.labelRes()),
                    options = TmdbPosterStyle.entries.map { stringResource(it.labelRes()) },
                    selectedIndex = state.posterStyle.ordinal,
                    onSelect = { index -> actions.setPosterStyle(TmdbPosterStyle.of(index)) },
                )
            }
        }
        SettingsGroup(title = null) {
            SettingsCard(SettingsCardPosition.SINGLE) {
                TmdbTextField(
                    label = stringResource(R.string.mdblist_api_key),
                    value = state.mdbListApiKey,
                    onValueChange = actions.setMdbListApiKey,
                    masked = true,
                    clearable = true,
                )
            }
        }
        DoubanBindingSettings(actions.saveDoubanBinding)
        SettingsGroup(title = null) {
            SettingsCard(SettingsCardPosition.FIRST) {
                TmdbTextField(
                    label = stringResource(R.string.tmdb_api_key),
                    value = state.apiKey,
                    onValueChange = actions.setApiKey,
                    masked = true,
                    clearable = true,
                )
            }
            SettingsCard(SettingsCardPosition.MIDDLE) {
                TmdbTextField(
                    label = stringResource(R.string.tmdb_api_base),
                    value = state.apiBase,
                    onValueChange = actions.setApiBase,
                    placeholder = com.github.avbox.osc.util.KVKeys.TMDB_API_BASE_DEFAULT,
                    errorText = if (state.apiBaseError) {
                        stringResource(R.string.tmdb_api_base_invalid)
                    } else {
                        null
                    },
                    onFocusLost = actions.commitApiBase,
                )
            }
            SettingsCard(SettingsCardPosition.MIDDLE) {
                TmdbTextField(
                    label = stringResource(R.string.tmdb_image_base),
                    value = state.imageBase,
                    onValueChange = actions.setImageBase,
                    placeholder = com.github.avbox.osc.util.KVKeys.TMDB_IMAGE_BASE_DEFAULT,
                    errorText = if (state.imageBaseError) {
                        stringResource(R.string.tmdb_api_base_invalid)
                    } else {
                        null
                    },
                    onFocusLost = actions.commitImageBase,
                )
            }
            SettingsCard(SettingsCardPosition.LAST) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = CardContentPadding, vertical = TestButtonSpacing),
                    horizontalArrangement = Arrangement.spacedBy(TestButtonSpacing),
                ) {
                    SettingsTestButton(
                        text = stringResource(
                            if (testing == TmdbTest.Api) R.string.tmdb_test_running else R.string.tmdb_test_api,
                        ),
                        onClick = actions.testApi,
                        loading = testing == TmdbTest.Api,
                        modifier = Modifier.weight(1f),
                    )
                    SettingsTestButton(
                        text = stringResource(
                            if (testing == TmdbTest.Image) R.string.tmdb_test_running else R.string.tmdb_test_image,
                        ),
                        onClick = actions.testImage,
                        loading = testing == TmdbTest.Image,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun TmdbTextField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String? = null,
    errorText: String? = null,
    masked: Boolean = false,
    clearable: Boolean = false,
    onFocusLost: () -> Unit = {},
) {
    var focused by remember { mutableStateOf(false) }
    SettingsTextFieldRow(
        label = label,
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier
            .padding(horizontal = CardContentPadding, vertical = FieldVerticalPadding)
            .onFocusChanged { focusState ->
                if (focused && !focusState.isFocused) onFocusLost()
                focused = focusState.isFocused
            },
        placeholder = placeholder,
        masked = masked,
        clearable = clearable,
        errorText = errorText,
    )
}

@Composable
private fun DoubanBindingSettings(onSave: (String, String, String) -> Boolean) {
    var title by remember { mutableStateOf("") }
    var year by remember { mutableStateOf("") }
    var link by remember { mutableStateOf("") }
    var saved by remember { mutableStateOf<Boolean?>(null) }
    SettingsGroup(title = stringResource(R.string.detail_bind_douban)) {
        SettingsCard(SettingsCardPosition.SINGLE) {
            Column {
                TmdbTextField(stringResource(R.string.douban_binding_title), title, { title = it; saved = null })
                TmdbTextField(stringResource(R.string.douban_binding_year), year, { year = it; saved = null })
                TmdbTextField(stringResource(R.string.detail_douban_link), link, { link = it; saved = null })
                Text(
                    stringResource(when (saved) {
                        true -> R.string.douban_binding_saved
                        false -> R.string.douban_binding_error
                        null -> R.string.detail_douban_clear
                    }),
                    modifier = Modifier.padding(horizontal = CardContentPadding),
                )
                TextButton(onClick = { saved = onSave(title, year, link) }) {
                    Text(stringResource(R.string.common_confirm))
                }
            }
        }
    }
}
