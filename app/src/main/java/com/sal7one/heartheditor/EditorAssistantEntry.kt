package com.sal7one.heartheditor

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import dev.hearth.core.automation.*
import dev.hearth.core.ui.*
import dev.hearth.editor.core.*

/** This entry stays in the workspace chrome; the modal owns only ephemeral review state. */
@Composable
internal fun EditorAssistantEntry(model: EditorViewModel, session: EditorSessionState, openAiModels: () -> Unit) {
    val project = session.project ?: return
    val dirty by model.draftDirty.collectAsState()
    val adapterBusy by model.adapterBusyState.collectAsState()
    val picker by model.pickerRequest.collectAsState()
    val copy =
        remember(session.preferences.language) { LocalAssistantCopy(session.preferences.language) }
    var open by rememberSaveable(project.id) { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.End,
    ) {
        HearthButton(
            copy.title,
            { open = true },
            icon = HearthIconName.Adjust,
            variant = HearthButtonVariant.Quiet,
            enabled = !dirty && !session.busy && !adapterBusy && picker == null,
            compact = true,
            modifier = Modifier.hearthTag("assistant.open"),
        )
    }
    if (open) LocalAssistantDialog(model, session, copy, openAiModels = {
        open = false
        openAiModels()
    }) { open = false }
}

@Composable
private fun LocalAssistantDialog(
    model: EditorViewModel,
    session: EditorSessionState,
    copy: LocalAssistantCopy,
    openAiModels: () -> Unit,
    close: () -> Unit,
) {
    val project = checkNotNull(session.project)
    val coordinator = model.localAssistant
    val state by coordinator.state.collectAsState()
    val setup by AiModelDownloads.state.collectAsState()
    val gemma = setup.status(CraftAssistantBackend.EMBEDDING_GEMMA)
    var instruction by rememberSaveable(project.id) { mutableStateOf("") }
    var half by rememberSaveable(project.id) { mutableStateOf<String?>(null) }
    var target by
        rememberSaveable(project.id) {
            mutableStateOf(
                project.tracks.firstOrNull { it.kind == TrackKind.VIDEO }?.clips?.firstOrNull()?.id
            )
        }
    var selected by rememberSaveable(project.id) { mutableStateOf<String?>(null) }
    var useImage by rememberSaveable(project.id) { mutableStateOf(false) }
    var explanation by remember { mutableStateOf<String?>(null) }
    val frame = session.image?.let { PhotoFrame(it.width, it.height) }
    val candidates =
        remember(project, frame, target) { coordinator.candidates(project, frame, target) }
    val candidate = candidates.firstOrNull { it.id == selected }
    val baselineRevision = remember { ProjectRevision.of(project) }
    val stale = baselineRevision != ProjectRevision.of(project)
    LaunchedEffect(stale, state.status) {
        if (stale && state.status.startsWith("Saved")) close()
    }
    val playback = remember { VideoPlaybackState() }
    DisposableEffect(coordinator) { onDispose { coordinator.cancel() } }
    HearthSheet(
        copy.title,
        {
            coordinator.cancel()
            close()
        },
        copy.close,
        height = HearthSheetHeight.Full,
        footer = {
            if (state.busy)
                HearthButton(
                    if (state.applying) state.status else copy.cancel,
                    coordinator::cancel,
                    Modifier.fillMaxWidth(),
                    variant = HearthButtonVariant.Secondary,
                    enabled = !state.applying,
                )
            else if (state.review != null)
                HearthButton(
                    copy.apply,
                    coordinator::apply,
                    Modifier.fillMaxWidth().hearthTag("assistant.apply"),
                    enabled = !stale,
                )
        },
    ) {
        Text(copy.experimental, style = HearthType.caption, color = HearthColors.textSecondary)
        Spacer(Modifier.height(12.dp))
        HearthTextField(
            instruction,
            {
                instruction = it.take(4096)
                explanation = null
                coordinator.clearReview()
            },
            copy.instruction,
            enabled = !state.busy && !stale,
            singleLine = false,
        )
        if (project.kind == ProjectKind.VIDEO) {
            HearthDropdown(
                copy.clip,
                project.tracks
                    .filter { it.kind == TrackKind.VIDEO }
                    .flatMap { it.clips }
                    .map { clip ->
                        HearthDropdownOption(
                            clip.id,
                            project.assets.single { it.id == clip.assetId }.displayName,
                            "${clip.durationUs / 1000000.0} s · ${clip.id}",
                        )
                    },
                target,
                {
                    target = it
                    selected = null
                    coordinator.clearReview()
                },
                enabled = !state.busy && !stale,
            )
        } else {
            Text(copy.quickHelp, style = HearthType.caption, color = HearthColors.textSecondary)
            HearthDropdown(
                copy.half,
                HalfToKeep.entries.map { HearthDropdownOption(it.name, it.name.lowercase()) },
                half,
                {
                    half = it
                    coordinator.clearReview()
                },
                enabled = !state.busy && !stale,
            )
            HearthButton(
                copy.quick,
                {
                    when (
                        val parsed =
                            LocalEditPlanner.quickPhoto(instruction, half?.let(HalfToKeep::valueOf))
                    ) {
                        is QuickEdit.Ready -> {
                            val match = candidates.firstOrNull { it.id == parsed.candidateId }
                            if (match == null) explanation = copy.unsupported
                            else {
                                selected = match.id
                                explanation = null
                                coordinator.review(project, match)
                            }
                        }
                        QuickEdit.ChooseHalf -> explanation = copy.half
                        QuickEdit.Unsupported -> explanation = copy.unsupported
                    }
                },
                Modifier.fillMaxWidth(),
                variant = HearthButtonVariant.Secondary,
                enabled = !state.busy && !stale && instruction.isNotBlank(),
            )
            HearthToggle(
                copy.includeImage,
                useImage,
                {
                    useImage = it
                    coordinator.clearReview()
                },
                enabled = !state.busy && !stale,
            )
        }
        Spacer(Modifier.height(12.dp))
        HearthButton(
            copy.rank,
            { coordinator.rank(project, candidates, instruction, useImage) },
            Modifier.fillMaxWidth(),
            enabled =
                gemma != CraftAssistantModelStatus.MISSING &&
                    !state.busy &&
                    !stale &&
                    instruction.isNotBlank() &&
                    candidates.isNotEmpty(),
        )
        HearthButton(
            aiText(session.preferences.language, "AI models in Settings", "نماذج الذكاء الاصطناعي في الإعدادات", "设置中的 AI 模型"),
            openAiModels,
            Modifier.fillMaxWidth(),
            variant = HearthButtonVariant.Secondary,
            enabled = !state.busy,
        )
        explanation?.let { Text(it, color = HearthColors.warning, style = HearthType.caption) }
        state.decision
            ?.takeIf {
                it.projectId == project.id && it.baseRevision == ProjectRevision.of(project)
            }
            ?.let { result ->
                Text(
                    "${result.backend.modelId} · ${result.scoreKind} · ${result.elapsedMs} ms",
                    style = HearthType.caption,
                    color = HearthColors.textSecondary,
                )
                result.ranked.take(3).forEach { score ->
                    val option = candidates.firstOrNull { it.id == score.candidateId }
                    if (option != null)
                        HearthButton(
                            option.description + " · " + String.format("%.3f", score.score),
                            {
                                selected = option.id
                                coordinator.review(project, option)
                            },
                            Modifier.fillMaxWidth(),
                            variant = HearthButtonVariant.Quiet,
                            enabled = !state.busy && !stale,
                        )
                }
            }
        if (candidates.isEmpty())
            Text(copy.unsupported, style = HearthType.caption, color = HearthColors.textSecondary)
        HearthDropdown(
            copy.choose,
            candidates.map { HearthDropdownOption(it.id, it.description) },
            selected,
            {
                selected = it
                coordinator.clearReview()
            },
            enabled = candidates.isNotEmpty() && !state.busy && !stale,
        )
        HearthButton(
            copy.preview,
            { candidate?.let { coordinator.review(project, it) } },
            Modifier.fillMaxWidth(),
            enabled = candidate != null && !state.busy && !stale,
        )
        if (state.status.isNotEmpty())
            Text(state.status, style = HearthType.caption, color = HearthColors.textSecondary)
        state.error?.let { Text(it, style = HearthType.body, color = HearthColors.danger) }
        if (stale) Text(copy.stale, color = HearthColors.warning)
        state.review?.let { review ->
            Text(copy.reviewNotice, style = HearthType.body, color = HearthColors.textPrimary)
            Text(
                review.candidate.description,
                style = HearthType.label,
                color = HearthColors.textPrimary,
            )
            if (review.photo != null && session.image != null) {
                Row(
                    Modifier.fillMaxWidth().height(200.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Image(
                        session.image.asImageBitmap(),
                        "Before",
                        Modifier.weight(1f).fillMaxHeight(),
                        contentScale = ContentScale.Fit,
                    )
                    Image(
                        review.photo.asImageBitmap(),
                        "After",
                        Modifier.weight(1f).fillMaxHeight(),
                        contentScale = ContentScale.Fit,
                    )
                }
                Text(
                    "${session.image.width} × ${session.image.height} → ${review.photo.width} × ${review.photo.height} px",
                    style = HearthType.numeric,
                    color = HearthColors.textPrimary,
                )
            }
            review.video?.let { render ->
                VideoArtifactPlayer(
                    render.file.absolutePath,
                    false,
                    model::message,
                    Modifier.fillMaxWidth().height(200.dp),
                    playback,
                )
                HearthButton(
                    if (playback.playing) "Pause preview" else "Play preview",
                    playback::toggle,
                    enabled = playback.ready,
                )
                Text(
                    "${review.base.timelineSequencePlan().durationUs / 1000000.0} → ${review.document.timelineSequencePlan().durationUs / 1000000.0} s · A1 stays at its absolute timeline time",
                    style = HearthType.caption,
                    color = HearthColors.textSecondary,
                )
            }
            Text(
                "Revision ${review.candidate.baseRevision.take(12)} · one saved request",
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
        }
    }
}
