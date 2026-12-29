package dev.hearth.feature.intake

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.*

enum class UnavailableIntakeKind {
    EXISTING_COPY,
    DOWNLOAD,
    READY,
    LINK_ERROR,
}

private data class UnavailableIntakePresentation(
    val stage: String,
    val heading: String,
    val detail: String,
    val missingRecord: String,
    val icon: HearthIconName,
    val accent: Color,
)

private fun UnavailableIntakeKind.presentation(language: AppLanguage) =
    when (this) {
        UnavailableIntakeKind.EXISTING_COPY ->
            UnavailableIntakePresentation(
                language.copy("Existing copy", "نسخة موجودة", "已有副本"),
                language.copy(
                    "No saved copy to verify",
                    "لا توجد نسخة محفوظة للتحقق منها",
                    "没有可验证的已保存副本",
                ),
                language.copy(
                    "A matching link alone cannot prove you have a copy. Hearth needs a local file record and a fresh size and fingerprint check.",
                    "تطابق الرابط وحده لا يثبت وجود نسخة. يحتاج Hearth إلى سجل ملف محلي وفحص جديد للحجم والبصمة.",
                    "仅凭相同链接无法证明已有副本。Hearth 需要本地文件记录，以及最新的大小和指纹校验。",
                ),
                language.copy(
                    "Local copy record unavailable",
                    "سجل النسخة المحلية غير متاح",
                    "本地副本记录不可用",
                ),
                HearthIconName.Shield,
                HearthColors.warning,
            )
        UnavailableIntakeKind.DOWNLOAD ->
            UnavailableIntakePresentation(
                language.copy("Download", "التنزيل", "下载"),
                language.copy(
                    "No download is running",
                    "لا يوجد تنزيل قيد التشغيل",
                    "没有正在进行的下载",
                ),
                language.copy(
                    "There is no download job for this page. Link downloads are not connected in this build, so there is no progress to show or cancel.",
                    "لا توجد مهمة تنزيل لهذه الصفحة. تنزيل الروابط غير متصل في هذا الإصدار، لذلك لا يوجد تقدم لعرضه أو إلغاؤه.",
                    "此页面没有下载任务。此版本尚未连接链接下载功能，因此没有可显示或取消的进度。",
                ),
                language.copy(
                    "Download job unavailable",
                    "مهمة التنزيل غير متاحة",
                    "下载任务不可用",
                ),
                HearthIconName.Download,
                HearthColors.ember,
            )
        UnavailableIntakeKind.READY ->
            UnavailableIntakePresentation(
                language.copy("Ready", "جاهز", "已就绪"),
                language.copy(
                    "No verified file is ready",
                    "لا يوجد ملف متحقق منه جاهز",
                    "没有已验证的可用文件",
                ),
                language.copy(
                    "A file must finish importing and pass verification before Hearth can open it or add it to a project.",
                    "يجب اكتمال استيراد الملف والتحقق منه قبل أن يتمكن Hearth من فتحه أو إضافته إلى مشروع.",
                    "文件必须完成导入并通过验证，Hearth 才能打开文件或将其添加到项目。",
                ),
                language.copy(
                    "Verified asset unavailable",
                    "الملف المتحقق منه غير متاح",
                    "已验证素材不可用",
                ),
                HearthIconName.Warning,
                HearthColors.warning,
            )
        UnavailableIntakeKind.LINK_ERROR ->
            UnavailableIntakePresentation(
                language.copy("Link error", "خطأ الرابط", "链接错误"),
                language.copy(
                    "No importer error to show",
                    "لا توجد رسالة خطأ من المستورد",
                    "没有可显示的导入错误",
                ),
                language.copy(
                    "This page needs an actual failed attempt. Hearth has no provider message to display, copy or retry here.",
                    "تحتاج هذه الصفحة إلى محاولة فاشلة فعلية. لا توجد هنا رسالة من المزوّد لعرضها أو نسخها أو إعادة محاولتها.",
                    "此页面需要一次真实失败的尝试。这里没有可显示、复制或重试的服务错误。",
                ),
                language.copy(
                    "Provider error record unavailable",
                    "سجل خطأ المزوّد غير متاح",
                    "服务错误记录不可用",
                ),
                HearthIconName.Warning,
                HearthColors.danger,
            )
    }

/** A restored destination without its owning provider record cannot imply a successful import. */
@Composable
fun IntakeUnavailableScreen(
    kind: UnavailableIntakeKind,
    language: AppLanguage,
    onBack: () -> Unit,
    onLinkForm: () -> Unit,
    onPhoto: () -> Unit,
    onVideo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val presentation = kind.presentation(language)
    IntakeFrame(
        language.copy("Import from link", "استيراد من رابط", "从链接导入"),
        language.copy("Back", "رجوع", "返回"),
        onBack,
        modifier,
    ) {
        IntakeCard(accent = presentation.accent) {
            Box(
                Modifier.size(56.dp)
                    .background(presentation.accent.copy(alpha = .13f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                HearthIcon(
                    presentation.icon,
                    null,
                    Modifier.size(28.dp),
                    presentation.accent,
                )
            }
            Text(
                presentation.stage,
                style = HearthType.label,
                color = presentation.accent,
            )
            Text(
                presentation.heading,
                style = HearthType.displayLarge,
                color = HearthColors.textPrimary,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                presentation.detail,
                style = HearthType.body,
                color = HearthColors.textSecondary,
            )
            IntakeNotice(
                presentation.missingRecord,
                HearthIconName.Info,
                presentation.accent,
            )
        }
        IntakeButton(
            language.copy("Back to link", "العودة إلى الرابط", "返回链接"),
            onLinkForm,
            Modifier.fillMaxWidth(),
            HearthIconName.Link,
            primary = true,
        )
        IntakeLocalMediaChoices(language, onPhoto, onVideo)
    }
}
