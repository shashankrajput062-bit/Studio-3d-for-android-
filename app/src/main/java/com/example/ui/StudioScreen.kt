package com.example.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.engine.math.Vec3
import com.example.engine.model.*
import com.example.engine.render.GlViewportRenderer
import com.example.engine.render.ViewportGLView
import com.example.ui.components.*
import com.example.ui.theme.*
import com.example.viewmodel.ActiveModal
import com.example.viewmodel.StudioViewModel
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudioScreen(viewModel: StudioViewModel = viewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var glRenderer by remember { mutableStateOf<GlViewportRenderer?>(null) }
    var pendingExportFormat by remember { mutableStateOf(ExportFormat.GLB) }

    // SAF Open Document Launcher (.obj, .gltf, .glb, .fbx, .stl, .py, .s3d)
    val openFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            val name = queryDisplayName(context, uri)
            viewModel.importModelFromUri(context, uri, name)
        }
    }

    // SAF Export Model Launcher
    val exportModelLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.exportModelToUri(context, uri, pendingExportFormat)
        }
    }

    // SAF Save Project (.s3d) Launcher
    val saveProjectLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.saveProjectToUri(context, uri)
        }
    }

    // Auto-dismiss status banner
    LaunchedEffect(state.statusBanner) {
        if (state.statusBanner != null) {
            delay(3200L)
            viewModel.clearStatusBanner()
        }
    }

    val cycleShading: () -> Unit = {
        val modes = ShadingMode.entries
        val next = modes[(modes.indexOf(state.graphics.shadingMode) + 1) % modes.size]
        viewModel.updateGraphics { it.copy(shadingMode = next) }
        viewModel.showBanner("Shading: ${next.label}")
    }

    val triggerRenderCapture: () -> Unit = {
        glRenderer?.requestRenderCapture { bmp ->
            viewModel.setRenderPreviewBitmap(bmp)
        } ?: viewModel.showBanner("Viewport initializing...")
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(StudioBg)
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val isWideLayout = maxWidth >= 680.dp
            val isCompactWidth = maxWidth < 600.dp

            Column(modifier = Modifier.fillMaxSize()) {
                // Top Header Bar
                StudioTopBar(
                    state = state,
                    isCompactWidth = isCompactWidth,
                    onUndo = viewModel::undo,
                    onRedo = viewModel::redo,
                    onTogglePlay = viewModel::togglePlayback,
                    onCycleShading = cycleShading,
                    onSaveProject = { saveProjectLauncher.launch("Studio3D_Scene.s3d") },
                    onOpenOrImport = { openFileLauncher.launch(arrayOf("*/*")) },
                    onOpenSettings = { viewModel.setActiveModal(ActiveModal.GRAPHICS_SETTINGS) },
                    onRenderCapture = triggerRenderCapture,
                    onOpenPython = { viewModel.setActiveModal(ActiveModal.PYTHON_CONSOLE) },
                    onOpenAddons = { viewModel.setActiveModal(ActiveModal.ADDON_MANAGER) },
                    onToggleTimeline = viewModel::toggleTimeline,
                    onResetCamera = { viewModel.snapCameraView("Iso") },
                    onClearAnnotations = viewModel::clearAnnotationsAndMeasurements
                )

                // Main Studio Workspace Row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Left Vertical Tool Dock
                    LeftToolDock(
                        state = state,
                        onSelectTool = viewModel::setActiveTool,
                        onSelectBrush = viewModel::setSculptBrush,
                        onExtrude = viewModel::editExtrudeFace,
                        onInset = viewModel::editInsetFace,
                        onSubdivide = viewModel::editSubdivideMesh,
                        onAddBone = viewModel::addBoneToSelectedArmature,
                        onResetPose = viewModel::resetArmaturePose,
                        onToggleOutliner = {
                            if (isWideLayout) viewModel.setActiveModal(ActiveModal.ADD_MENU)
                            else viewModel.toggleInspectorDrawer()
                        }
                    )

                    // Center Column: 3D Viewport + Bottom Floating Shelf
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .padding(end = if (isWideLayout) 0.dp else 10.dp, bottom = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // 3D Viewport Card
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .clip(RoundedCornerShape(16.dp))
                                .border(1.dp, StudioBorder, RoundedCornerShape(16.dp))
                        ) {
                            ViewportGLView(
                                snapshot = state.toViewportSnapshot(),
                                callbacks = viewModel,
                                onStatsUpdated = viewModel::updateRenderStats,
                                onRendererReady = { glRenderer = it },
                                modifier = Modifier.fillMaxSize()
                            )

                            ViewportOverlayHud(
                                state = state,
                                isCompactWidth = isCompactWidth,
                                onSetMode = viewModel::setViewportMode,
                                onSnapView = viewModel::snapCameraView,
                                onSculptRadiusChange = viewModel::setSculptRadius,
                                onSculptStrengthChange = viewModel::setSculptStrength,
                                onSetFrame = viewModel::setFrame,
                                onInsertKeyframe = viewModel::insertKeyframe
                            )
                        }

                        // Bottom Floating Shelf
                        BottomShelf(
                            onAddClick = { viewModel.setActiveModal(ActiveModal.ADD_MENU) },
                            onQuickPrimitive = viewModel::addPrimitive,
                            onOpenMaterial = { viewModel.setActiveModal(ActiveModal.MATERIAL_EDITOR) },
                            onOpenImport = { openFileLauncher.launch(arrayOf("*/*")) },
                            onOpenExport = { viewModel.setActiveModal(ActiveModal.EXPORT_SHEET) },
                            onOpenPython = { viewModel.setActiveModal(ActiveModal.PYTHON_CONSOLE) },
                            onOpenAddons = { viewModel.setActiveModal(ActiveModal.ADDON_MANAGER) },
                            modifier = Modifier.align(Alignment.CenterHorizontally)
                        )
                    }

                    // Docked Right Sidebar on Landscape / Tablet (matches reference screenshot)
                    if (isWideLayout) {
                        RightInspectorPanel(
                            state = state,
                            onSelectObject = viewModel::selectObject,
                            onToggleVisibility = viewModel::toggleVisibility,
                            onDuplicateObject = viewModel::duplicateObject,
                            onDeleteObject = viewModel::deleteObject,
                            onAddClick = { viewModel.setActiveModal(ActiveModal.ADD_MENU) },
                            onRenameSelected = { newName ->
                                viewModel.updateSelectedObject { it.copy(name = newName) }
                            },
                            onUpdateTransform = { loc, rot, scl ->
                                viewModel.updateSelectedObject { it.copy(location = loc, rotationDeg = rot, scale = scl) }
                            },
                            onOpenModal = viewModel::setActiveModal,
                            modifier = Modifier.width(248.dp)
                        )
                    }
                }
            }

            // Portrait / Compact Drawer Sheet for Scene Collection & Object Properties
            if (!isWideLayout && state.showInspectorDrawer) {
                ModalBottomSheet(
                    onDismissRequest = { viewModel.toggleInspectorDrawer(false) },
                    containerColor = StudioPanel,
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                ) {
                    Box(modifier = Modifier.fillMaxWidth().height(520.dp).padding(horizontal = 8.dp)) {
                        RightInspectorPanel(
                            state = state,
                            onSelectObject = viewModel::selectObject,
                            onToggleVisibility = viewModel::toggleVisibility,
                            onDuplicateObject = viewModel::duplicateObject,
                            onDeleteObject = viewModel::deleteObject,
                            onAddClick = {
                                viewModel.toggleInspectorDrawer(false)
                                viewModel.setActiveModal(ActiveModal.ADD_MENU)
                            },
                            onRenameSelected = { newName ->
                                viewModel.updateSelectedObject { it.copy(name = newName) }
                            },
                            onUpdateTransform = { loc, rot, scl ->
                                viewModel.updateSelectedObject { it.copy(location = loc, rotationDeg = rot, scale = scl) }
                            },
                            onOpenModal = { modal ->
                                viewModel.toggleInspectorDrawer(false)
                                viewModel.setActiveModal(modal)
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }
        }

        // Floating Status Toast Banner
        AnimatedVisibility(
            visible = state.statusBanner != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 58.dp)
        ) {
            Surface(
                color = StudioPanelElevated.copy(alpha = 0.96f),
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, CyanGlow.copy(alpha = 0.7f))
            ) {
                Text(
                    text = state.statusBanner.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = TextPrimary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }
        }

        // Modals & Tool Sheets
        StudioModalsHost(
            state = state,
            viewModel = viewModel,
            onImportAddonFile = { openFileLauncher.launch(arrayOf("*/*")) },
            onExportFormat = { fmt ->
                pendingExportFormat = fmt
                exportModelLauncher.launch("Studio3D_Export.${fmt.extension}")
            },
            onRenderCapture = triggerRenderCapture,
            onSaveRenderToGallery = {
                state.renderedPreviewBitmap?.let { bmp ->
                    viewModel.saveRenderToGallery(context, bmp)
                }
            }
        )
    }
}

private fun queryDisplayName(context: Context, uri: Uri): String {
    var name = uri.lastPathSegment ?: "model"
    context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (idx >= 0 && cursor.moveToFirst()) {
            name = cursor.getString(idx) ?: name
        }
    }
    return name
}
