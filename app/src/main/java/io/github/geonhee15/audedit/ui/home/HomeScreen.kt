package io.github.geonhee15.audedit.ui.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.geonhee15.audedit.AppViewModel
import io.github.geonhee15.audedit.model.Project
import io.github.geonhee15.audedit.model.formatTime
import io.github.geonhee15.audedit.ui.common.ConfirmDialog
import io.github.geonhee15.audedit.ui.common.GradientButton
import io.github.geonhee15.audedit.ui.common.TextInputDialog
import io.github.geonhee15.audedit.ui.theme.Palette
import io.github.geonhee15.audedit.ui.theme.trackColor
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sin

@Composable
fun HomeScreen(vm: AppViewModel) {
    var creating by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<Project?>(null) }
    var deleting by remember { mutableStateOf<Project?>(null) }
    val projects = vm.projects

    Box(
        Modifier
            .fillMaxSize()
            .background(Palette.Background)
    ) {
        // Soft glow behind the header.
        Box(
            Modifier
                .fillMaxWidth()
                .height(320.dp)
                .background(
                    Brush.radialGradient(
                        colors = listOf(Palette.Violet.copy(alpha = 0.28f), Color.Transparent),
                        center = Offset(180f, -60f),
                        radius = 900f,
                    )
                )
        )
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 28.dp, bottom = 130.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item { Header(projects.size) }
            if (projects.isEmpty()) {
                item { EmptyState() }
            } else {
                items(projects, key = { it.id }) { project ->
                    ProjectCard(
                        project = project,
                        onOpen = { vm.open(project) },
                        onRename = { renaming = project },
                        onDuplicate = { vm.duplicate(project) },
                        onDelete = { deleting = project },
                    )
                }
            }
        }
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Palette.Background)))
                .navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, top = 30.dp, bottom = 20.dp),
        ) {
            GradientButton(
                text = "새 프로젝트",
                icon = Icons.Rounded.Add,
                onClick = { creating = true },
                modifier = Modifier.fillMaxWidth(),
                height = 56.dp,
            )
        }
    }

    if (creating) {
        TextInputDialog(
            title = "새 프로젝트",
            initial = "프로젝트 ${projects.size + 1}",
            confirmLabel = "만들기",
            onDismiss = { creating = false },
            onConfirm = {
                creating = false
                vm.create(it)
            },
        )
    }
    renaming?.let { project ->
        TextInputDialog(
            title = "이름 바꾸기",
            initial = project.name,
            confirmLabel = "저장",
            onDismiss = { renaming = null },
            onConfirm = {
                vm.rename(project, it)
                renaming = null
            },
        )
    }
    deleting?.let { project ->
        ConfirmDialog(
            title = "프로젝트 삭제",
            body = "'${project.name}' 프로젝트와 그 안의 오디오가 모두 삭제돼요. 되돌릴 수 없어요.",
            confirmLabel = "삭제",
            destructive = true,
            onDismiss = { deleting = null },
            onConfirm = {
                vm.delete(project)
                deleting = null
            },
        )
    }
}

@Composable
private fun Header(count: Int) {
    Column(Modifier.padding(bottom = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(15.dp))
                    .background(Palette.AccentBrush),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.GraphicEq, contentDescription = null, tint = Color.White, modifier = Modifier.size(28.dp))
            }
            Spacer(Modifier.width(12.dp))
            Text("AudEdit", fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.5).sp)
        }
        Spacer(Modifier.height(14.dp))
        Text(
            "녹음하고, 쌓고, 다듬는 나만의 오디오 작업실",
            color = Palette.TextDim,
            fontSize = 15.sp,
        )
        Spacer(Modifier.height(22.dp))
        Text(
            if (count == 0) "프로젝트" else "프로젝트 $count",
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = Palette.TextDim,
        )
    }
}

@Composable
private fun EmptyState() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(Palette.Surface)
            .border(1.dp, Palette.Outline, RoundedCornerShape(24.dp))
            .padding(horizontal = 24.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Thumbnail(seed = 7, color = Palette.Violet, modifier = Modifier.size(width = 150.dp, height = 60.dp))
        Spacer(Modifier.height(22.dp))
        Text("아직 프로젝트가 없어요", fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(
            "새 프로젝트를 만들고 파일을 불러오거나\n바로 녹음해서 레이어를 쌓아보세요.",
            color = Palette.TextDim,
            fontSize = 14.sp,
            textAlign = TextAlign.Center,
            lineHeight = 21.sp,
        )
    }
}

@Composable
private fun ProjectCard(
    project: Project,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val color = trackColor(abs(project.id.hashCode()))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(Palette.Surface)
            .border(1.dp, Palette.Outline, RoundedCornerShape(22.dp))
            .clickable(onClick = onOpen)
            .padding(start = 14.dp, top = 14.dp, bottom = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(64.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Brush.linearGradient(listOf(color.copy(alpha = 0.35f), color.copy(alpha = 0.12f)))),
            contentAlignment = Alignment.Center,
        ) {
            Thumbnail(seed = project.id.hashCode(), color = color, modifier = Modifier.size(width = 44.dp, height = 34.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                project.name,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(7.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Meta(Icons.Rounded.Schedule, formatTime(project.length, tenths = false))
                Spacer(Modifier.width(12.dp))
                Meta(Icons.Rounded.Layers, "레이어 ${project.tracks.size}")
            }
            Spacer(Modifier.height(5.dp))
            Text(formatDate(project.modifiedAt), color = Palette.TextFaint, fontSize = 12.sp)
        }
        Box {
            IconButton(onClick = { menu = true }) {
                Icon(Icons.Rounded.MoreVert, contentDescription = "더보기", tint = Palette.TextDim)
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = Palette.SurfaceHigh) {
                DropdownMenuItem(
                    text = { Text("이름 바꾸기") },
                    leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null) },
                    onClick = {
                        menu = false
                        onRename()
                    },
                )
                DropdownMenuItem(
                    text = { Text("복제") },
                    leadingIcon = { Icon(Icons.Rounded.ContentCopy, contentDescription = null) },
                    onClick = {
                        menu = false
                        onDuplicate()
                    },
                )
                DropdownMenuItem(
                    text = { Text("삭제", color = Palette.Red) },
                    leadingIcon = { Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = Palette.Red) },
                    onClick = {
                        menu = false
                        onDelete()
                    },
                )
            }
        }
    }
}

@Composable
private fun Meta(icon: ImageVector, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = Palette.TextDim, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(4.dp))
        Text(text, color = Palette.TextDim, fontSize = 13.sp)
    }
}

/** Decorative waveform; the shape is derived from [seed] so each project gets its own. */
@Composable
private fun Thumbnail(seed: Int, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val bars = (size.width / 6.dp.toPx()).toInt().coerceAtLeast(5)
        val gap = size.width / bars
        val barWidth = gap * 0.55f
        for (i in 0 until bars) {
            val wave = abs(sin(seed * 0.37 + i * 1.7)) * 0.6 + abs(sin(seed * 0.11 + i * 0.6)) * 0.4
            val h = (size.height * (0.2f + 0.8f * wave.toFloat())).coerceAtMost(size.height)
            drawRoundRect(
                color = color,
                topLeft = Offset(i * gap + (gap - barWidth) / 2, (size.height - h) / 2),
                size = Size(barWidth, h),
                cornerRadius = CornerRadius(barWidth / 2),
            )
        }
    }
}

private fun formatDate(millis: Long): String {
    if (millis <= 0) return ""
    return SimpleDateFormat("yyyy.MM.dd  HH:mm", Locale.getDefault()).format(Date(millis))
}
