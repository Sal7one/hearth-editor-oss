package com.sal7one.heartheditor

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.*

internal class OsPickerCopy(private val language: AppLanguage) {
    private fun text(en: String, ar: String, zh: String) =
        when (language) {
            AppLanguage.EN -> en
            AppLanguage.AR -> ar
            AppLanguage.ZH -> zh
        }

    val pending
        get() =
            text(
                "Finish the current file choice first",
                "أكمل اختيار الملف الحالي أولًا",
                "请先完成当前文件选择",
            )

    val storageUnavailable
        get() =
            text(
                "Open library storage before choosing a file",
                "افتح تخزين المكتبة قبل اختيار ملف",
                "请先恢复媒体库存储，再选择文件",
            )

    val waiting
        get() = text("Waiting for the file chooser", "بانتظار اختيار الملف", "正在等待文件选择器")

    val returned
        get() =
            text(
                "File selected. Waiting for the editor…",
                "تم اختيار الملف. بانتظار المحرر…",
                "已选择文件。正在等待编辑器…",
            )

    val interruptedHint
        get() =
            text(
                "If the chooser was interrupted, dismiss this request and choose again.",
                "إذا توقف اختيار الملف، ألغِ هذا الطلب ثم اختر مرة أخرى.",
                "如果文件选择被中断，请取消此请求后重新选择。",
            )

    val dismiss
        get() = text("Dismiss request", "إلغاء الطلب", "取消请求")

    val unavailable
        get() = text("Cannot open the file chooser", "تعذّر فتح اختيار الملفات", "无法打开文件选择器")

    val invalidResult
        get() =
            text(
                "The file chooser did not return a supported content URI",
                "لم يُرجع اختيار الملفات مرجع محتوى مدعومًا",
                "文件选择器未返回受支持的内容 URI",
            )

    val originChanged
        get() =
            text(
                "The editor changed while the chooser was open. Choose the file again from the intended screen.",
                "تغيّر المحرر أثناء اختيار الملف. اختر الملف مجددًا من الشاشة المطلوبة.",
                "选择文件时编辑器已更改。请在目标页面重新选择文件。",
            )

    val keptInLibrary
        get() =
            text(
                "File imported into the library. The current screen was kept.",
                "تم استيراد الملف إلى المكتبة مع إبقاء الشاشة الحالية.",
                "文件已导入媒体库，当前页面保持不变。",
            )

    val exportInterrupted
        get() =
            text(
                "The prepared export was interrupted. Choose Export again.",
                "توقف التصدير المُجهّز. اختر التصدير مرة أخرى.",
                "准备好的导出已中断，请重新选择导出。",
            )
}

@Composable
internal fun OsPickerNotice(
    request: OsPickerRequest,
    language: AppLanguage,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val copy = OsPickerCopy(language)
    HearthCard(modifier.fillMaxWidth().hearthTag("picker.pending")) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                if (request.phase == OsPickerPhase.RETURNED) copy.returned else copy.waiting,
                style = HearthType.headline,
                color = HearthColors.textPrimary,
            )
            Text(
                copy.interruptedHint,
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
            HearthButton(
                copy.dismiss,
                onDismiss,
                Modifier.fillMaxWidth(),
                icon = HearthIconName.Close,
                variant = HearthButtonVariant.Secondary,
                compact = true,
            )
        }
    }
}
