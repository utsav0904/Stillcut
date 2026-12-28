package dev.stillcut

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.*

@Composable
fun Welcome(loading: Boolean, settings: () -> Unit, resume: (() -> Unit)?, pick: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val height = maxHeight
        val compact = height < 720.dp
        Column(Modifier.widthIn(max = 530.dp).fillMaxSize().verticalScroll(rememberScrollState())
            .heightIn(min = height).padding(horizontal = 26.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(37.dp).background(colors.primary, RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center) {
                    Image(painterResource(R.drawable.launcher_foreground), null,
                        Modifier.requiredSize(58.dp), colorFilter = ColorFilter.tint(colors.onPrimary))
                }
                Spacer(Modifier.width(10.dp))
                Text(stringResource(R.string.app_name), fontSize = 25.sp, fontWeight = FontWeight.ExtraBold, color = colors.onSurface,
                    letterSpacing = (-1).sp, modifier = Modifier.weight(1f))
                RoundButton(R.drawable.ic_settings, "Settings", enabled = !loading, action = settings)
            }
            Spacer(Modifier.weight(1f).heightIn(min = 22.dp))
            StackArt(Modifier.clickable(enabled = !loading, onClickLabel = "Select video", onClick = pick).fillMaxWidth().height((height * .375f).coerceIn(216.dp, 352.dp)))
            Spacer(Modifier.height(if (compact) 24.dp else 34.dp))
            Text(stringResource(R.string.ui_video_to_frames), color = colors.onSurface, textAlign = TextAlign.Center,
                fontSize = if (this@BoxWithConstraints.maxWidth < 370.dp) 33.sp else 39.sp, letterSpacing = (-1.65).sp,
                fontWeight = FontWeight.ExtraBold, lineHeight = 46.sp)
            Spacer(Modifier.height(12.dp))
            Text(if (LocalPreferences.current.ai.enabled)
                "Turn a clip into photos and let on-device AI highlight the sharpest frames."
                else "Choose a moment in your video and save individual frames as photos.",
                Modifier.widthIn(max = 320.dp), color = colors.onSurfaceVariant, textAlign = TextAlign.Center,
                fontSize = 16.sp, lineHeight = 24.sp)
            Spacer(Modifier.weight(1.15f).heightIn(min = 30.dp))
            if (resume != null) TextButton(onClick = resume, enabled = !loading) { Text(stringResource(R.string.ui_resume_last_selection)) }
            Action(stringResource(if (loading) R.string.open_video else R.string.select_video), R.drawable.ic_video_library,
                busy = loading, action = pick)
            Row(Modifier.padding(top = 19.dp, bottom = if (compact) 20.dp else 32.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Symbol(R.drawable.ic_lock, size = 15.dp, tint = colors.onSurfaceVariant)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.ui_your_video_stays_on_your_device), fontSize = 13.sp, color = colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun StackArt(modifier: Modifier) {
    val entrance = rememberEntrance()
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val side = minOf(maxWidth * .69f, maxHeight * .84f)
        val shape = RoundedCornerShape(side * .115f)
        val base = colors.primaryContainer
        for (i in listOf(-1, 1, 0)) {
            Box(Modifier.size(side).graphicsLayer {
                val fan = entrance.value
                rotationZ = i * 13f * fan
                translationX = i * size.width * .185f * fan
                translationY = size.height * (if (i == 0) -.01f else .023f) * fan
                scaleX = if (i == 0) 1f else .93f
                scaleY = scaleX
            }.shadow(if (i == 0) 13.dp else 7.dp, shape, ambientColor = Color(0xFF535082),
                spotColor = Color(0xFF535082)).background(Color.White, shape)
                .padding(5.dp).clip(RoundedCornerShape(side * .10f)).background(base)) {
                Image(painterResource(R.drawable.jump), null,
                    Modifier.fillMaxSize().graphicsLayer {
                        if (i != 0) { scaleX = 1.26f; scaleY = 1.26f; translationX = -i * size.width * .1f }
                    }, contentScale = ContentScale.Crop)
                if (i != 0) Box(Modifier.fillMaxSize().background(Color(0x664C3BB4)))
                else Row(Modifier.align(Alignment.BottomStart).padding(13.dp)
                    .background(Color(0xB20F1522), CircleShape).padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Canvas(Modifier.size(11.dp)) {
                        drawPath(Path().apply {
                            moveTo(0f, 0f); lineTo(size.width*.9f, size.height/2)
                            lineTo(0f, size.height); close()
                        }, Color.White)
                    }
                    Spacer(Modifier.width(5.dp))
                    Text(stringResource(R.string.ui_00_03_24), fontSize = 11.sp, color = Color.White, fontWeight = FontWeight.Bold)
                }
            }
        }
        Box(Modifier.size(side * .29f).offset(x = side * .438f, y = -side * .425f)
            .graphicsLayer { rotationZ = 12f * entrance.value; scaleX = entrance.value; scaleY = scaleX },
            contentAlignment = Alignment.Center) {
            Box(Modifier.fillMaxSize().drawWithCache {
                val edge = Path()
                for (n in 0..360) {
                    val a = 2 * PI * n / 360
                    val r = size.width * (.458 + .034 * cos(12 * a))
                    val x = size.width / 2f + (cos(a) * r).toFloat()
                    val y = size.height / 2f + (sin(a) * r).toFloat()
                    if (n == 0) edge.moveTo(x,y) else edge.lineTo(x,y)
                }
                edge.close()
                onDrawBehind { drawPath(edge, Lime) }
            })
            Symbol(R.drawable.ic_auto_awesome, size = side * .15f, tint = Ink)
        }
    }
}
