package com.example.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BrightnessAuto
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.outlined.Casino
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.R
import com.example.model.AppTab
import com.example.ui.components.RecordMicDialog
import com.example.ui.components.TrimAudioDialog
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.StudioScreen
import com.example.ui.screens.VariationsScreen
import com.example.ui.theme.ThemeMode
import java.util.Locale

private sealed interface PendingWavExport {
    data object Studio : PendingWavExport
    data class Variation(val index: Int) : PendingWavExport
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SonoForgeApp(
    viewModel: SonoForgeViewModel,
) {
    val context = LocalContext.current
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }

    val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
    val studio by viewModel.studio.collectAsStateWithLifecycle()
    val playback by viewModel.playback.collectAsStateWithLifecycle()
    val trimSession by viewModel.trimSession.collectAsStateWithLifecycle()
    val showRecordDialog by viewModel.showRecordDialog.collectAsStateWithLifecycle()
    val recording by viewModel.recording.collectAsStateWithLifecycle()
    val variations by viewModel.variations.collectAsStateWithLifecycle()
    val allPatches by viewModel.allPatches.collectAsStateWithLifecycle()
    val filteredPatches by viewModel.filteredPatches.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val libraryFilter by viewModel.libraryFilter.collectAsStateWithLifecycle()

    var pendingWavExport by remember { mutableStateOf<PendingWavExport?>(null) }

    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: AppTab.STUDIO.route

    fun navigateToTab(tab: AppTab) {
        if (currentRoute == tab.route) return
        navController.navigate(tab.route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    // Collect one-shot messages
    LaunchedEffect(Unit) {
        viewModel.messages.collect { msg ->
            if (msg is UiMessage.Res) {
                val text = if (msg.arg1 != null) {
                    context.getString(msg.resId, msg.arg1)
                } else {
                    context.getString(msg.resId)
                }
                snackbarHostState.showSnackbar(text)
            }
        }
    }

    // Zero-permission SAF launchers
    val defaultImportedName = stringResource(R.string.default_imported_name)
    val defaultRecordedName = stringResource(R.string.default_recorded_name)

    val audioPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            navigateToTab(AppTab.STUDIO)
            viewModel.importAudioUri(uri, defaultImportedName)
        }
    }

    val jsonPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            navigateToTab(AppTab.STUDIO)
            viewModel.importRecipeJson(uri)
        }
    }

    val wavSaver = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("audio/wav"),
    ) { uri ->
        val target = pendingWavExport
        pendingWavExport = null
        if (uri != null && target != null) {
            when (target) {
                PendingWavExport.Studio -> viewModel.exportStudioWav(uri)
                is PendingWavExport.Variation -> viewModel.exportVariationWav(uri, target.index)
            }
        }
    }

    val jsonSaver = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) viewModel.exportStudioJson(uri)
    }

    val zipSaver = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        if (uri != null) viewModel.exportSelectedVariationsZip(uri)
    }

    val gamePackSaver = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        if (uri != null) viewModel.exportGamePackZip(uri)
    }

    // On-demand microphone permission launcher
    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            viewModel.openRecordDialog()
        } else {
            viewModel.emitMessage(R.string.record_permission_denied)
        }
    }

    fun requestMicRecord() {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) {
            viewModel.openRecordDialog()
        } else {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    fun launchImportAudio() {
        audioPicker.launch(arrayOf("audio/*"))
    }

    // Global dialogs (mic & trim)
    if (showRecordDialog) {
        RecordMicDialog(
            state = recording,
            onStart = { viewModel.startRecording(defaultRecordedName) },
            onStopAndUse = { viewModel.stopRecordingAndUse() },
            onCancel = { viewModel.closeRecordDialog() },
        )
    }

    trimSession?.let { session ->
        TrimAudioDialog(
            session = session,
            isPlayingPreview = playback.isPlaying && playback.activeTag == "trim",
            onRangeChange = { s, e -> viewModel.updateTrimRange(s, e) },
            onTogglePreview = { viewModel.toggleTrimPreview() },
            onCancel = { viewModel.cancelTrim() },
            onConfirm = { viewModel.confirmTrim() },
        )
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 680.dp

        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                        titleContentColor = MaterialTheme.colorScheme.onBackground,
                    ),
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Filled.GraphicEq,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(24.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.titleLarge,
                            )
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = { viewModel.cycleTheme() },
                            modifier = Modifier.testTag("toggle_theme_button"),
                        ) {
                            Icon(
                                imageVector = when (themeMode) {
                                    ThemeMode.LIGHT -> Icons.Filled.LightMode
                                    ThemeMode.DARK -> Icons.Filled.DarkMode
                                    ThemeMode.AUTO -> Icons.Filled.BrightnessAuto
                                },
                                contentDescription = stringResource(R.string.cd_toggle_theme),
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    },
                )
            },
            bottomBar = {
                if (!useRail) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        tonalElevation = 2.dp,
                    ) {
                        AppTab.entries.forEach { tab ->
                            val selected = currentRoute == tab.route
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateToTab(tab) },
                                icon = {
                                    Icon(
                                        imageVector = tabIcon(tab, selected),
                                        contentDescription = stringResource(tabLabelRes(tab)),
                                    )
                                },
                                label = { Text(stringResource(tabLabelRes(tab))) },
                                modifier = Modifier.testTag("nav_${tab.route}"),
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                if (useRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface,
                    ) {
                        AppTab.entries.forEach { tab ->
                            val selected = currentRoute == tab.route
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateToTab(tab) },
                                icon = {
                                    Icon(
                                        imageVector = tabIcon(tab, selected),
                                        contentDescription = stringResource(tabLabelRes(tab)),
                                    )
                                },
                                label = { Text(stringResource(tabLabelRes(tab))) },
                                modifier = Modifier.testTag("nav_${tab.route}"),
                            )
                        }
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = AppTab.STUDIO.route,
                    modifier = Modifier.weight(1f),
                ) {
                    composable(AppTab.STUDIO.route) {
                        StudioScreen(
                            stage = studio,
                            playback = playback,
                            libraryPatches = allPatches,
                            onImportAudio = ::launchImportAudio,
                            onRecordMic = ::requestMicRecord,
                            onImportJson = { jsonPicker.launch(arrayOf("application/json", "text/plain")) },
                            onDismissError = { viewModel.dismissError() },
                            onTogglePlay = { viewModel.toggleStudioPlay() },
                            onSelectSource = { viewModel.selectAudioSource(it) },
                            onToggleLoop = { viewModel.toggleLoop() },
                            onRerollSeed = { viewModel.rerollSeed() },
                            onSave = { viewModel.saveCurrentPatch() },
                            onRename = { viewModel.renameCurrentPatch(it) },
                            onExportWav = {
                                pendingWavExport = PendingWavExport.Studio
                                wavSaver.launch("${viewModel.suggestedBaseSlug()}.wav")
                            },
                            onExportJson = {
                                jsonSaver.launch("${viewModel.suggestedBaseSlug()}_recette.json")
                            },
                            onExportGamePack = {
                                gamePackSaver.launch("${viewModel.suggestedBaseSlug()}_pack_jeu.zip")
                            },
                            onCopyJson = {
                                val json = viewModel.currentBundleJson() ?: return@StudioScreen
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("SonoForge JSON", json))
                                viewModel.emitMessage(R.string.dna_json_copied)
                            },
                            onResetParams = { viewModel.resetParams() },
                            onUpdateLive = { viewModel.updateParamsLive(it) },
                            onCommit = { viewModel.commitParamsAndSynthesize() },
                            onUpdateAndSynthesize = { auto, fn -> viewModel.updateAndSynthesize(auto, fn) },
                            onToggleLock = { viewModel.toggleLock(it) },
                            onApplyPreset = { viewModel.applyQuickPreset(it) },
                            onSelectMorphPatch = { viewModel.selectMorphTarget(it) },
                            onClearMorph = { viewModel.clearMorphTarget() },
                            onUpdateMorphMix = { viewModel.updateMorphMix(it) },
                            onUpdateMorphMode = { viewModel.updateMorphMode(it) },
                            onCommitMorph = { viewModel.commitMorph() },
                            onBakeMorph = { viewModel.bakeMorph() },
                            onAddSceneLayer = { viewModel.addSceneLayer(it) },
                            onUpdateSceneLayerLive = { id, fn -> viewModel.updateSceneLayerLive(id, fn) },
                            onUpdateSceneLayerCommit = { id, fn -> viewModel.updateSceneLayerAndSynthesize(id, autoPlay = true, transform = fn) },
                            onRemoveSceneLayer = { viewModel.removeSceneLayer(it) },
                        )
                    }

                    composable(AppTab.VARIATIONS.route) {
                        VariationsScreen(
                            studio = studio,
                            state = variations,
                            playback = playback,
                            onGoToStudio = { navigateToTab(AppTab.STUDIO) },
                            onSetIntensity = { viewModel.setVariationIntensity(it) },
                            onSetCount = { viewModel.setVariationCount(it) },
                            onToggleRanges = { viewModel.toggleRangesExpanded() },
                            onUpdateRanges = { viewModel.updateMutationRanges(it) },
                            onRegenerate = { viewModel.regenerateVariations() },
                            onToggleBurst = { viewModel.toggleBurstTest() },
                            onPlayVariation = { viewModel.playVariation(it) },
                            onToggleSelect = { viewModel.toggleVariationSelected(it) },
                            onToggleSelectAll = { viewModel.toggleSelectAllVariations() },
                            onOpenInStudio = { idx ->
                                viewModel.loadVariationIntoStudio(idx)
                                navigateToTab(AppTab.STUDIO)
                            },
                            onExportSingleWav = { idx ->
                                pendingWavExport = PendingWavExport.Variation(idx)
                                val file = String.format(Locale.US, "%s_%02d.wav", viewModel.suggestedBaseSlug(), idx + 1)
                                wavSaver.launch(file)
                            },
                            onExportZip = {
                                zipSaver.launch("${viewModel.suggestedBaseSlug()}_variantes.zip")
                            },
                        )
                    }

                    composable(AppTab.LIBRARY.route) {
                        LibraryScreen(
                            totalCount = allPatches.size,
                            patches = filteredPatches,
                            searchQuery = searchQuery,
                            activeFilter = libraryFilter,
                            playback = playback,
                            onSearchChange = { viewModel.setSearchQuery(it) },
                            onFilterChange = { viewModel.setLibraryFilter(it) },
                            onImportAudio = ::launchImportAudio,
                            onOpenPatch = { id ->
                                viewModel.openPatchInStudio(id) { navigateToTab(AppTab.STUDIO) }
                            },
                            onQuickPlay = { viewModel.quickPlayPatch(it) },
                            onToggleFavorite = { id, cur -> viewModel.togglePatchFavorite(id, cur) },
                            onRenamePatch = { id, name -> viewModel.renamePatch(id, name) },
                            onDuplicatePatch = { viewModel.duplicatePatch(it) },
                            onDeletePatch = { viewModel.deletePatch(it) },
                        )
                    }
                }
            }
        }
    }
}

private fun tabLabelRes(tab: AppTab): Int = when (tab) {
    AppTab.STUDIO -> R.string.nav_studio
    AppTab.VARIATIONS -> R.string.nav_variations
    AppTab.LIBRARY -> R.string.nav_library
}

private fun tabIcon(tab: AppTab, selected: Boolean) = when (tab) {
    AppTab.STUDIO -> if (selected) Icons.Filled.GraphicEq else Icons.Outlined.Tune
    AppTab.VARIATIONS -> if (selected) Icons.Filled.Casino else Icons.Outlined.Casino
    AppTab.LIBRARY -> if (selected) Icons.Filled.LibraryMusic else Icons.Outlined.LibraryMusic
}
