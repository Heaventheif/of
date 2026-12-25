@file:Suppress("MagicNumber")

package org.openfilemanager.imageedit.ui

import org.openfilemanager.core.NameRules
import androidx.compose.ui.platform.LocalDensity
import org.openfilemanager.ui.components.LocalOfmContentColor
import org.openfilemanager.ui.uiStartAlign
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.RotateRight
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.Brush
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.Compare
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Loop
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import org.openfilemanager.core.imageedit.FloatRect
import org.openfilemanager.imageedit.EditorEvent
import org.openfilemanager.imageedit.EditorSessions
import org.openfilemanager.imageedit.EditorUiState
import org.openfilemanager.imageedit.ImageEditorViewModel
import org.openfilemanager.imageedit.R
import org.openfilemanager.imageedit.engine.ImageExporter
import org.openfilemanager.imageedit.model.EditorTool
import org.openfilemanager.imageedit.model.ExportFormat
import org.openfilemanager.ui.BidiText
import org.openfilemanager.ui.R as UiR
import org.openfilemanager.ui.common.LocalSnack
import org.openfilemanager.ui.components.ActionSheet
import org.openfilemanager.ui.components.DialogAction
import org.openfilemanager.ui.components.OfmChip
import org.openfilemanager.ui.components.OfmCircularProgress
import org.openfilemanager.ui.components.OfmDialog
import org.openfilemanager.ui.components.OfmDivider
import org.openfilemanager.ui.components.OfmIcon
import org.openfilemanager.ui.components.OfmIconButton
import org.openfilemanager.ui.components.OfmText
import org.openfilemanager.ui.components.OfmTextButton
import org.openfilemanager.ui.components.OfmTextField
import org.openfilemanager.ui.components.SheetAction
import org.openfilemanager.ui.components.SnackKind
import org.openfilemanager.ui.components.avoidBySnackbar
import org.openfilemanager.ui.components.cancelAction
import org.openfilemanager.ui.theme.OfmTheme
import org.openfilemanager.ui.theme.Spacing
import java.io.File
import kotlin.math.roundToInt

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ImageEditorScreen(
    path: String,
    resume: Boolean = false,
    session: Long = 0L,
    fonts: org.openfilemanager.imageedit.engine.EditorFonts,
    scanFiles: (List<String>) -> Unit,
    onBack: () -> Unit,
    onSaved: () -> Unit = {}
) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as android.app.Application
    val sessions: EditorSessions = viewModel()
    val owner = remember(session) { sessions.ownerFor(session) }
    DisposableEffect(session) {
        onDispose {
            var c: android.content.Context? = ctx
            while (c is android.content.ContextWrapper && c !is android.app.Activity) c = c.baseContext
            if ((c as? android.app.Activity)?.isChangingConfigurations != true) sessions.release(session)
        }
    }
    val vm: ImageEditorViewModel = viewModel(viewModelStoreOwner = owner, key = "imageeditor:$path") {
        ImageEditorViewModel(app, path, resumeDraft = resume, fonts = fonts, scanFiles = scanFiles)
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val preview by vm.preview.collectAsStateWithLifecycle()
    val liveCut by vm.liveCut.collectAsStateWithLifecycle()
    val snack = LocalSnack.current

    LaunchedEffect(Unit) {
        vm.events.collect { e ->
            when (e) {
                is EditorEvent.Saved -> {
                    snack.show(ctx.getString(R.string.ie_saved_to, File(e.path).name), SnackKind.SUCCESS)
                    onSaved()
                }
                is EditorEvent.Failed -> snack.show(ctx.getString(e.res), SnackKind.ERROR)
                is EditorEvent.Message -> snack.show(ctx.getString(e.res), SnackKind.INFO)
            }
        }
    }

    var showDiscard by remember { mutableStateOf(false) }
    var showSaveSheet by remember { mutableStateOf(false) }
    var showSaveDialog by remember { mutableStateOf(false) }
    var showReplaceConfirm by remember { mutableStateOf(false) }

    var panelOpen by rememberSaveable { mutableStateOf(true) }
    var lastTool by rememberSaveable { mutableStateOf(state.tool.name) }
    LaunchedEffect(state.tool) {
        if (state.tool.name != lastTool) {
            lastTool = state.tool.name
            panelOpen = true
        }
    }

    // Single back path shared by the system BackHandler and the TopBar
    // navigation icon so both honor the unsaved-changes discard dialog.
    val handleBack = {
        if (!state.saving) {
            if (state.dirty) showDiscard = true else onBack()
        }
    }

    BackHandler { handleBack() }

    val cropRect = state.cropSession?.frame
    val onCropRectChange: (FloatRect?) -> Unit = { rect ->
        if (rect != null) vm.updateCropFrame(rect) else vm.cancelCropSession()
    }

    BoxWithConstraints(
        Modifier.fillMaxSize().background(OfmTheme.colors.canvas)
            .statusBarsPadding().imePadding()
    ) {
    val imeVisible = WindowInsets.isImeVisible
    val panelMax = if (imeVisible) maxHeight * 0.36f else minOf(300.dp, maxHeight * 0.45f)
    CompositionLocalProvider(
        LocalPanelMaxHeight provides panelMax,
        org.openfilemanager.ui.components.LocalOfmContentColor provides OfmTheme.colors.textPrimary
    ) {
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Spacing.xs),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OfmIconButton(handleBack, enabled = !state.saving) {
                OfmIcon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(UiR.string.ui_back))
            }
            OfmText(
                BidiText.wrap(state.name),
                style = OfmTheme.typography.itemTitle,
                maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = uiStartAlign(),
                modifier = Modifier.weight(1f)
            )
            val comparePress = remember { MutableInteractionSource() }
            val comparing by comparePress.collectIsPressedAsState()
            var compareToggle by rememberSaveable { mutableStateOf(false) }
            val showOriginal = comparing || compareToggle
            LaunchedEffect(comparing, compareToggle) { vm.setShowOriginal(showOriginal) }
            OfmIconButton(
                onClick = { compareToggle = !compareToggle },
                // A hold only peeks at the original: the long-press path consumes
                // the gesture, so the release does not also toggle. TalkBack and
                // keyboard activation take the click path and do toggle.
                onLongClick = {
                    // No action: the press state already shows the original.
                },
                interactionSource = comparePress,
                enabled = state.dirty && !state.saving,
                modifier = Modifier.semantics { role = Role.Button }
            ) {
                OfmIcon(
                    Icons.Outlined.Compare,
                    stringResource(if (compareToggle) R.string.ie_compare_off else R.string.ie_compare),
                    tint = if (compareToggle) OfmTheme.colors.accent
                    else org.openfilemanager.ui.components.LocalOfmContentColor.current
                )
            }
            OfmIconButton({ vm.undo() }, enabled = state.canUndo && !state.saving) {
                OfmIcon(Icons.AutoMirrored.Outlined.Undo, stringResource(UiR.string.ui_undo))
            }
            OfmIconButton({ vm.redo() }, enabled = state.canRedo && !state.saving) {
                OfmIcon(Icons.AutoMirrored.Outlined.Redo, stringResource(R.string.ie_redo))
            }
            OfmIconButton(
                { if (state.dirty) showSaveSheet = true },
                enabled = state.dirty && !state.saving
            ) {
                if (state.saving) OfmCircularProgress(Modifier.size(20.dp), strokeWidth = 2.dp)
                else OfmIcon(
                    Icons.Outlined.Save, stringResource(UiR.string.ui_save),
                    tint = if (state.dirty) OfmTheme.colors.accent else LocalOfmContentColor.current
                )
            }
        }

        // Canvas drawing is not clipped by default: a zoomed or panned image
        // would paint over the top bar and hide back / undo / redo.
        Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
            when {
                state.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    OfmCircularProgress()
                }
                state.failed -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        OfmText(
                            stringResource(R.string.ie_load_failed),
                            color = OfmTheme.colors.textSecondary
                        )
                        Spacer(Modifier.height(Spacing.md))
                        OfmTextButton(onBack) { OfmText(stringResource(UiR.string.ui_back)) }
                    }
                }
                else -> EditorCanvas(
                    state = state,
                    preview = preview,
                    controller = vm,
                    fonts = fonts,
                    cropRect = cropRect,
                    onCropRectChange = onCropRectChange,
                    liveCut = liveCut
                )
            }
        }

        AnimatedVisibility(visible = state.tool != EditorTool.NONE) {
            Column(Modifier.avoidBySnackbar().fillMaxWidth()) {
                OfmDivider(color = OfmTheme.colors.borderDecorative)
                PanelHandle(open = panelOpen, onOpenChange = { panelOpen = it })
                AnimatedVisibility(visible = panelOpen) {
                    EditorToolPanel(vm, state)
                }
            }
        }

        if (!imeVisible) Box(
            Modifier.avoidBySnackbar().fillMaxWidth().background(OfmTheme.colors.surface)
                .navigationBarsPadding()
        ) {
            if (state.tool == EditorTool.NONE) OfmDivider(color = OfmTheme.colors.borderDecorative)
            LazyRow(
                Modifier.fillMaxWidth().padding(horizontal = Spacing.sm, vertical = Spacing.sm),
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
            ) {
                items(TOOLBAR_ITEMS) { (tool, icon, labelRes, shortRes) ->
                    val isToolSelected = state.tool == tool
                    val isSelected = isToolSelected
                    val tint = if (isToolSelected) OfmTheme.colors.accent
                    else OfmTheme.colors.textSecondary
                    Column(
                        Modifier
                            .widthIn(min = 60.dp)
                            .clip(OfmTheme.shapes.lg)
                            .background(
                                if (isToolSelected) OfmTheme.colors.accentContainer else Color.Transparent,
                                OfmTheme.shapes.lg
                            )
                            .semantics { role = Role.Button; selected = isSelected }
                            .clickable { vm.selectTool(tool) }
                            .padding(horizontal = Spacing.xs, vertical = Spacing.sm),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        // The visible label below already names the tool.
                        OfmIcon(icon, null, tint = tint)
                        Spacer(Modifier.height(Spacing.xs))
                        OfmText(
                            stringResource(shortRes),
                            style = OfmTheme.typography.label,
                            maxLines = 1,
                            color = tint
                        )
                    }
                }
            }
        }
    }
    }
    }

    if (showDiscard) {
        OfmDialog(
            title = stringResource(R.string.ie_discard_title),
            onDismiss = { showDiscard = false },
            text = { OfmText(stringResource(R.string.ie_discard_body)) },
            confirm = DialogAction(
                stringResource(R.string.ie_discard),
                { showDiscard = false; vm.discardDraft(); onBack() },
                destructive = true
            ),
            neutral = DialogAction(stringResource(UiR.string.ui_save), { showDiscard = false; showSaveSheet = true }),
            dismiss = DialogAction(stringResource(R.string.ie_keep_editing), { showDiscard = false })
        )
    }

    if (showSaveSheet) {
        ActionSheet(
            BidiText.wrap(state.name),
            listOf(
                SheetAction(Icons.Outlined.Save, stringResource(R.string.ie_save_as_new)) {
                    showSaveDialog = true
                },
                SheetAction(
                    Icons.Outlined.Loop, stringResource(R.string.ie_replace_original),
                    destructive = true, dividerBefore = true
                ) {
                    showReplaceConfirm = true
                }
            )
        ) { showSaveSheet = false }
    }

    if (showSaveDialog) {
        SaveDialog(
            defaultName = ImageExporter.defaultCopyName(path),
            hasCut = state.cutOps.isNotEmpty(),
            fullSize = exportSizeOf(state, 1f),
            onSave = { name, format, quality, scale, background ->
                showSaveDialog = false
                vm.saveCopy(name, format, quality, scale, background)
            },
            onDismiss = { showSaveDialog = false }
        )
    }

    if (showReplaceConfirm) {
        val ext = path.substringAfterLast('.', "").lowercase()
        val replaceable = replaceableFormats.contains(ext) &&
            !(state.cutOps.isNotEmpty() && (ext == "jpg" || ext == "jpeg"))
        OfmDialog(
            title = stringResource(R.string.ie_replace_original),
            onDismiss = { showReplaceConfirm = false },
            text = {
                OfmText(
                    if (replaceable) stringResource(R.string.ie_replace_warning)
                    else stringResource(R.string.ie_replace_unsupported)
                )
            },
            confirm = if (replaceable) DialogAction(stringResource(R.string.ie_replace_confirm), {
                showReplaceConfirm = false
                vm.replaceOriginal(90)
            }, destructive = true) else null,
            dismiss = DialogAction(stringResource(UiR.string.ui_cancel), { showReplaceConfirm = false })
        )
    }
}

@Composable
private fun PanelHandle(open: Boolean, onOpenChange: (Boolean) -> Unit) {
    var dragged by remember { mutableFloatStateOf(0f) }
    val threshold = with(LocalDensity.current) { 16.dp.toPx() }
    val dragState = rememberDraggableState { dragged += it }
    Box(
        Modifier
            .fillMaxWidth()
            .height(48.dp)
            .background(OfmTheme.colors.surface)
            .draggable(
                state = dragState,
                orientation = Orientation.Vertical,
                onDragStarted = { dragged = 0f },
                onDragStopped = {
                    if (dragged > threshold) onOpenChange(false) else if (dragged < -threshold) onOpenChange(true)
                    dragged = 0f
                }
            )
            .clickable(role = Role.Button) { onOpenChange(!open) },
        contentAlignment = Alignment.Center
    ) {
        OfmIcon(
            if (open) Icons.Outlined.KeyboardArrowDown else Icons.Outlined.KeyboardArrowUp,
            stringResource(if (open) R.string.ie_panel_collapse else R.string.ie_panel_expand),
            tint = OfmTheme.colors.textSecondary
        )
    }
}

private val replaceableFormats = setOf("jpg", "jpeg", "png", "webp")

private fun exportSizeOf(state: EditorUiState, scale: Float): Pair<Int, Int> {
    val (pw, ph) = state.transform.preCropSize(state.docW, state.docH)
    val crop = state.transform.crop
    val w = (crop?.width ?: pw) * scale
    val h = (crop?.height ?: ph) * scale
    return maxOf(1, w.roundToInt()) to maxOf(1, h.roundToInt())
}

private data class ToolbarItem(
    val tool: EditorTool,
    val icon: ImageVector,
    val labelRes: Int,
    val shortRes: Int
)

private val TOOLBAR_ITEMS: List<ToolbarItem> = listOf(
    ToolbarItem(EditorTool.ADJUST, Icons.Outlined.Tune, R.string.ie_tool_adjust, R.string.ie_short_adjust),
    ToolbarItem(EditorTool.CROP, Icons.Outlined.Crop, R.string.ie_tool_crop, R.string.ie_short_crop),
    ToolbarItem(EditorTool.CUT, Icons.Outlined.ContentCut, R.string.ie_tool_cut, R.string.ie_short_cut),
    ToolbarItem(
        EditorTool.ROTATE, Icons.AutoMirrored.Outlined.RotateRight,
        R.string.ie_tool_rotate, R.string.ie_short_rotate
    ),
    ToolbarItem(EditorTool.TEXT, Icons.Outlined.TextFields, R.string.ie_tool_text, R.string.ie_short_text),
    ToolbarItem(EditorTool.DRAW, Icons.Outlined.Brush, R.string.ie_tool_draw, R.string.ie_short_draw),
    ToolbarItem(EditorTool.SHAPES, Icons.Outlined.Category, R.string.ie_tool_shapes, R.string.ie_short_shapes),
    ToolbarItem(EditorTool.IMAGE, Icons.Outlined.AddPhotoAlternate, R.string.ie_tool_image, R.string.ie_short_image)
)

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
@Suppress("FunctionNaming", "LongMethod", "CyclomaticComplexMethod")
private fun SaveDialog(
    defaultName: String,
    hasCut: Boolean = false,
    fullSize: Pair<Int, Int> = 1 to 1,
    onSave: (String, ExportFormat, Int, Float, Long?) -> Unit,
    onDismiss: () -> Unit
) {
    var name by rememberSaveable { mutableStateOf(defaultName) }
    var format by rememberSaveable { mutableStateOf((if (hasCut) ExportFormat.PNG else ExportFormat.JPEG).name) }
    var quality by rememberSaveable { mutableIntStateOf(90) }
    var sizeIdx by rememberSaveable { mutableIntStateOf(0) }
    val bgTransparent = -1L
    var background by rememberSaveable { mutableStateOf(if (hasCut) bgTransparent else 0xFFFFFFFFL) }
    val fmt = ExportFormat.valueOf(format)
    val scale = EXPORT_SCALES[sizeIdx]
    // Coerce transparent to white when the format cannot store alpha.
    LaunchedEffect(fmt) {
        if (fmt == ExportFormat.JPEG && background == bgTransparent) background = 0xFFFFFFFFL
    }

    // An empty field falls back to the default name, so only typed text is checked.
    val invalidName = name.isNotEmpty() && NameRules.problem(name) != null

    OfmDialog(
        title = stringResource(R.string.ie_save_as_new),
        onDismiss = onDismiss,
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm)
            ) {
                OfmTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = stringResource(R.string.ie_file_name),
                    error = if (invalidName) stringResource(R.string.ie_invalid_name) else null,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                    verticalArrangement = Arrangement.spacedBy(Spacing.xs)
                ) {
                    ExportFormat.entries.forEach { f ->
                        OfmChip(
                            role = Role.RadioButton,
                            selected = fmt == f,
                            onClick = { format = f.name },
                            label = {
                                OfmText(
                                    stringResource(
                                        when (f) {
                                            ExportFormat.JPEG -> R.string.ie_format_jpeg
                                            ExportFormat.PNG -> R.string.ie_format_png
                                            ExportFormat.WEBP -> R.string.ie_format_webp
                                        }
                                    )
                                )
                            }
                        )
                    }
                }
                if (hasCut && fmt == ExportFormat.JPEG) {
                    OfmText(
                        stringResource(R.string.ie_cut_jpeg_note),
                        style = OfmTheme.typography.label,
                        color = OfmTheme.colors.danger
                    )
                }
                OfmText(
                    stringResource(R.string.ie_export_background),
                    style = OfmTheme.typography.label
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                    verticalArrangement = Arrangement.spacedBy(Spacing.xs)
                ) {
                    if (fmt == ExportFormat.PNG || fmt == ExportFormat.WEBP) {
                        OfmChip(
                            role = Role.RadioButton,
                            selected = background == bgTransparent,
                            onClick = { background = bgTransparent },
                            label = { OfmText(stringResource(R.string.ie_export_bg_transparent)) }
                        )
                    }
                    OfmChip(
                        role = Role.RadioButton,
                        selected = background == 0xFFFFFFFFL,
                        onClick = { background = 0xFFFFFFFFL },
                        label = { OfmText(stringResource(R.string.ie_export_bg_white)) }
                    )
                    OfmChip(
                        role = Role.RadioButton,
                        selected = background == 0xFF000000L,
                        onClick = { background = 0xFF000000L },
                        label = { OfmText(stringResource(R.string.ie_export_bg_black)) }
                    )
                }
                if (fmt != ExportFormat.PNG) {
                    OfmText(
                        stringResource(R.string.ie_quality) + ": \u2066" + quality + "\u2069",
                        style = OfmTheme.typography.label,
                        color = OfmTheme.colors.textSecondary
                    )
                    EditorSlider(quality.toFloat(), 40f..100f, onValueChange = { quality = it.toInt() })
                }
                OfmText(
                    stringResource(R.string.ie_export_size),
                    style = OfmTheme.typography.label
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                    verticalArrangement = Arrangement.spacedBy(Spacing.xs)
                ) {
                    EXPORT_SCALES.forEachIndexed { i, s ->
                        OfmChip(
                            role = Role.RadioButton,
                            selected = sizeIdx == i,
                            onClick = { sizeIdx = i },
                            label = {
                                OfmText(
                                    if (i == 0) stringResource(R.string.ie_size_original)
                                    else stringResource(
                                        R.string.ie_size_result,
                                        (fullSize.first * s).roundToInt(), (fullSize.second * s).roundToInt()
                                    ),
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        )
                    }
                }
                OfmText(
                    stringResource(R.string.ie_save_dir_hint),
                    style = OfmTheme.typography.label,
                    color = OfmTheme.colors.textSecondary
                )
            }
        },
        confirm = DialogAction(stringResource(UiR.string.ui_save), {
            val bg: Long? = if (background == bgTransparent) null else background
            onSave(name.ifEmpty { defaultName }, fmt, quality, scale, bg)
        }, enabled = !invalidName),
        dismiss = cancelAction(onDismiss)
    )
}

private val EXPORT_SCALES = listOf(1f, 0.75f, 0.5f, 0.25f)
