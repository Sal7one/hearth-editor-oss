package dev.hearth.feature.compare

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.*

internal typealias CompareChange = ((ComparisonSession) -> ComparisonSession) -> Unit

@Composable
internal fun CompareImageControls(
    session: ComparisonSession,
    language: AppLanguage,
    onChange: CompareChange,
    onPick: (CompareSlot) -> Unit,
    onRefreshPhoto: () -> Unit,
    busy: Boolean,
) {
    fun t(en: String, ar: String, zh: String) = language.compareText(en, ar, zh)
    CompareSlot.entries.forEach { slot ->
        val image = session.image(slot)
        HearthCard(Modifier.fillMaxWidth()) {
            Text(
                "${slot.name} · ${image?.title ?: t("Choose another image", "اختر صورة أخرى", "选择另一张图片")}",
                style = HearthType.headline,
                color = if (slot == CompareSlot.A) HearthColors.photo else HearthColors.video,
            )
            if (image != null) {
                Text(
                    "${image.width} × ${image.height} px · ${image.provenance}",
                    style = HearthType.caption,
                    color = HearthColors.textSecondary,
                )
                HearthRulerSlider(
                    session.placement(slot).opacity.toFloat(),
                    { v ->
                        onChange { it.place(slot, it.placement(slot).copy(opacity = v.toDouble())) }
                    },
                    t("Opacity ${slot.name}", "شفافية ${slot.name}", "不透明度 ${slot.name}"),
                    "${compareNumber(session.placement(slot).opacity * 100)}%",
                    range = 0f..1f,
                    step = .01f,
                    enabled = !busy,
                )
            }
            HearthButton(
                if (image == null)
                    t("Choose image ${slot.name}", "اختر صورة ${slot.name}", "选择图片 ${slot.name}")
                else
                    t(
                        "Replace image ${slot.name}",
                        "استبدل صورة ${slot.name}",
                        "替换图片 ${slot.name}",
                    ),
                { onPick(slot) },
                Modifier.fillMaxWidth().hearthTag("compare.pick.${slot.name.lowercase()}"),
                variant = HearthButtonVariant.Secondary,
                icon = HearthIconName.Photo,
                enabled = !busy,
            )
        }
    }
    HearthSegmentedControl(
        listOf(t("Move A", "تحريك A", "移动 A"), t("Move B", "تحريك B", "移动 B")),
        session.selected.ordinal,
        { i -> onChange { it.copy(selected = CompareSlot.entries[i]) } },
        Modifier.fillMaxWidth(),
        enabled = !busy,
        revealSelection = false,
    )
    val slot = session.selected
    val image = session.image(slot)
    val p = session.placement(slot)
    key(slot, image?.fileName) {
        HearthCard(Modifier.fillMaxWidth().hearthTag("compare.placement")) {
            Text(
                t(
                    "Position ${slot.name} · canvas px",
                    "موضع ${slot.name} · بكسل اللوحة",
                    "位置 ${slot.name} · 画布 px",
                ),
                style = HearthType.headline,
                color = HearthColors.textPrimary,
            )
            Text(
                t(
                    "Origin at A's top-left. Only the selected image moves.",
                    "الأصل أعلى يسار A. تتحرك الصورة المحددة فقط.",
                    "原点为 A 的左上角。仅移动选中的图片。",
                ),
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CompareNumberField(
                    p.x,
                    "X · px",
                    language,
                    { v ->
                        onChange { it.place(slot, it.placement(slot).copy(x = checkNotNull(v))) }
                    },
                    Modifier.weight(1f).hearthTag("compare.x"),
                    enabled = image != null && !busy,
                )
                CompareNumberField(
                    p.y,
                    "Y · px",
                    language,
                    { v ->
                        onChange { it.place(slot, it.placement(slot).copy(y = checkNotNull(v))) }
                    },
                    Modifier.weight(1f).hearthTag("compare.y"),
                    enabled = image != null && !busy,
                )
            }
            CompareNumberField(
                p.scale * 100,
                t("Image scale · %", "مقياس الصورة · %", "图片缩放 · %"),
                language,
                { v ->
                    onChange {
                        it.place(slot, it.placement(slot).copy(scale = checkNotNull(v) / 100))
                    }
                },
                Modifier.fillMaxWidth(),
                range = 10.0..1000.0,
                enabled = image != null && !busy,
            )
            val step = 1.0
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                listOf(
                        Triple(HearthIconName.NudgeLeft, -step, 0.0),
                        Triple(HearthIconName.NudgeUp, 0.0, -step),
                        Triple(HearthIconName.NudgeDown, 0.0, step),
                        Triple(HearthIconName.NudgeRight, step, 0.0),
                    )
                    .forEachIndexed { index, (icon, x, y) ->
                        val labels =
                            listOf(
                                t("Left 1 px", "يسار بكسل واحد", "左移 1 px"),
                                t("Up 1 px", "أعلى بكسل واحد", "上移 1 px"),
                                t("Down 1 px", "أسفل بكسل واحد", "下移 1 px"),
                                t("Right 1 px", "يمين بكسل واحد", "右移 1 px"),
                            )
                        HearthIconButton(
                            icon,
                            labels[index],
                            {
                                onChange { s ->
                                    val old = s.placement(slot)
                                    s.place(
                                        slot,
                                        old.copy(
                                            x = (old.x + x).coerceIn(-1e6, 1e6),
                                            y = (old.y + y).coerceIn(-1e6, 1e6),
                                        ),
                                    )
                                }
                            },
                            Modifier.hearthTag("compare.nudge.$index"),
                            enabled = image != null && !busy,
                        )
                    }
            }
            HearthButton(
                if (session.freeMove)
                    t(
                        "Free move on · ${slot.name}",
                        "التحريك الحر مفعّل · ${slot.name}",
                        "自由移动已开 · ${slot.name}",
                    )
                else
                    t(
                        "Enable free move · ${slot.name}",
                        "فعّل التحريك الحر · ${slot.name}",
                        "启用自由移动 · ${slot.name}",
                    ),
                { onChange { it.copy(freeMove = !it.freeMove) } },
                Modifier.fillMaxWidth().hearthTag("compare.free_move"),
                icon = HearthIconName.Move,
                variant =
                    if (session.freeMove) HearthButtonVariant.Primary
                    else HearthButtonVariant.Secondary,
                enabled = image != null && !busy,
            )
            HearthButton(
                t("Reset position & scale", "إعادة الموضع والمقياس", "重置位置与缩放"),
                {
                    onChange {
                        it.place(slot, it.placement(slot).copy(x = 0.0, y = 0.0, scale = 1.0))
                    }
                },
                Modifier.fillMaxWidth(),
                variant = HearthButtonVariant.Quiet,
                enabled = image != null && !busy,
            )
            HearthButton(
                t("Centre ${slot.name} in A", "وسّط ${slot.name} داخل A", "将 ${slot.name} 居中于 A"),
                {
                    onChange { s ->
                        val src = checkNotNull(s.image(slot))
                        val old = s.placement(slot)
                        s.place(
                            slot,
                            old.copy(
                                x = (s.imageA.width - src.width * old.scale) / 2,
                                y = (s.imageA.height - src.height * old.scale) / 2,
                            ),
                        )
                    }
                },
                Modifier.fillMaxWidth(),
                variant = HearthButtonVariant.Quiet,
                enabled = image != null && !busy,
            )
        }
    }
    if (session.layout == CompareLayout.OVERLAY)
        HearthButton(
            t(
                "${session.front.name} on top · swap order",
                "${session.front.name} في الأعلى · تبديل الترتيب",
                "${session.front.name} 在上 · 交换顺序",
            ),
            {
                onChange {
                    it.copy(front = if (it.front == CompareSlot.A) CompareSlot.B else CompareSlot.A)
                }
            },
            Modifier.fillMaxWidth(),
            icon = HearthIconName.Layers,
            variant = HearthButtonVariant.Secondary,
            enabled = !busy,
        )
    HearthButton(
        t("Refresh A from current photo", "تحديث A من الصورة الحالية", "从当前照片刷新 A"),
        onRefreshPhoto,
        Modifier.fillMaxWidth(),
        variant = HearthButtonVariant.Quiet,
        enabled = !busy,
    )
    Text(
        t(
            "A is a frozen copy. Photo edits do not change it automatically.",
            "A نسخة ثابتة. تعديلات الصورة لا تغيّرها تلقائيًا.",
            "A 是固定副本，照片编辑不会自动更新它。",
        ),
        style = HearthType.caption,
        color = HearthColors.textSecondary,
    )
}
