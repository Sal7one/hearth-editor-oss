package dev.hearth.feature.export

import androidx.compose.foundation.layout.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.JobState
import dev.hearth.core.ui.*

@Composable
fun JobsScreen(state: JobsState, onAction: (JobsAction) -> Unit, modifier: Modifier = Modifier) {
    val l = state.language
    ExportFrame(
        l.copy("Jobs", "المهام", "任务"),
        l.copy("Back", "رجوع", "返回"),
        { onAction(JobsAction.Back) },
        modifier,
        action = {
            HearthIconButton(
                HearthIconName.Settings,
                l.copy("Settings", "الإعدادات", "设置"),
                { onAction(JobsAction.Settings) },
            )
        },
        footer = { JobsBottomNavigation(l, onAction) },
    ) {
        Text(
            l.copy(
                "Photo exports you save appear here.",
                "تظهر هنا الصور التي تصدّرها وتحفظها.",
                "保存的照片导出任务会显示在这里。",
            ),
            style = HearthType.body,
            color = HearthColors.textSecondary,
        )
        if (state.runsInBackground)
            Text(
                l.copy(
                    "Downloads and exports continue when you leave.",
                    "تستمر التنزيلات والتصديرات عند مغادرتك.",
                    "离开页面后，下载和导出仍会继续。",
                ),
                style = HearthType.body,
                color = HearthColors.textSecondary,
            )
        state.error?.let {
            ExportCard(
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                accent = HearthColors.danger,
            ) {
                ExportNotice(it, HearthIconName.Error, HearthColors.danger)
                if (state.canRetryLoad)
                    HearthButton(
                        l.copy("Retry loading jobs", "إعادة تحميل المهام", "重试加载任务"),
                        { onAction(JobsAction.Refresh) },
                        variant = HearthButtonVariant.Secondary,
                        icon = HearthIconName.Refresh,
                        compact = true,
                    )
            }
        }
        if (state.loading)
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(
                    Modifier.size(22.dp),
                    color = HearthColors.ember,
                    strokeWidth = 2.dp,
                )
                Text(
                    l.copy("Loading jobs…", "جارٍ تحميل المهام…", "正在加载任务…"),
                    style = HearthType.body,
                    color = HearthColors.textSecondary,
                )
            }
        if (state.jobs.isEmpty() && !state.loading && state.error == null)
            ExportCard {
                HearthIcon(HearthIconName.Jobs, null, Modifier.size(40.dp), HearthColors.ember)
                Text(
                    l.copy("No jobs yet", "لا توجد مهام بعد", "还没有任务"),
                    style = HearthType.title,
                    color = HearthColors.textPrimary,
                )
                Text(
                    l.copy(
                        "Tracked photo exports appear here when you save them.",
                        "تظهر هنا مهام تصدير الصور المتتبعة عند حفظها.",
                        "保存照片时，已跟踪的导出任务会显示在这里。",
                    ),
                    style = HearthType.body,
                    color = HearthColors.textSecondary,
                )
            }
        val groups =
            listOf(
                l.copy("In progress", "قيد التنفيذ", "进行中") to
                    state.jobs.filter {
                        it.state == JobState.RUNNING || it.state == JobState.CANCEL_REQUESTED
                    },
                l.copy("Waiting", "في الانتظار", "等待中") to
                    state.jobs.filter { it.state == JobState.QUEUED },
                l.copy("History", "السجل", "历史记录") to
                    state.jobs
                        .filter { it.state.isTerminal }
                        .sortedByDescending { it.updatedAtEpochMs },
            )
        groups.forEach { (heading, jobs) ->
            if (jobs.isNotEmpty()) {
                Text(heading, style = HearthType.headline, color = HearthColors.textSecondary)
                jobs.forEach { job -> key(job.id) { JobCard(job, state, onAction) } }
            }
        }
    }
}

@Composable
private fun JobsBottomNavigation(
    l: dev.hearth.core.model.AppLanguage,
    onAction: (JobsAction) -> Unit,
) {
    HearthBottomNav(
        listOf(
            HearthNavItem("home", l.copy("Home", "الرئيسية", "首页"), HearthIconName.Home),
            HearthNavItem("agents", l.copy("Agents", "الوكلاء", "智能体"), HearthIconName.Sparkles),
            HearthNavItem("library", l.copy("Library", "المكتبة", "媒体库"), HearthIconName.Library),
            HearthNavItem("jobs", l.copy("Jobs", "المهام", "任务"), HearthIconName.Jobs),
        ),
        "jobs",
        { id ->
            when (id) {
                "home" -> onAction(JobsAction.Home)
                "agents" -> onAction(JobsAction.Agents)
                "library" -> onAction(JobsAction.Library)
                else -> Unit
            }
        },
        Modifier.fillMaxWidth(),
    )
}
