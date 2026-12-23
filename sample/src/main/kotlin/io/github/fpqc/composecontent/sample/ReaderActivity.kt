package io.github.fpqc.composecontent.sample

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.fpqc.composecontent.ResidentMotion
import io.github.fpqc.composecontent.ResidentViewport
import io.github.fpqc.composecontent.Transition
import kotlinx.coroutines.launch

class ReaderActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val reference = intent.getBooleanExtra("reference", false)
        val effect = when (intent.getStringExtra("transition")) {
            "shader" -> DemoBlend()
            "fade" -> Transition.Fade
            else -> Transition.Slide
        }
        setContent { Reader(reference, effect) }
    }
}

private val Ink = Color(0xff173a34)
private val Paper = Color(0xfffcf5e4)
private val LocalInk = compositionLocalOf { Ink }
private val titles = listOf("The inlet", "Tide marks", "The crossing", "Home waters")
private val paragraphs = listOf(
    "The tide had gone out in the night. By morning, a small island stood where our map showed open water.",
    "A line of shells crossed the sand. We followed it until the print of a single bare foot turned inland.",
    "The boat made no sound. Only the wake showed us how quickly the shore was drawing near.",
    "At dusk the island slipped beneath the waves again. This time we knew where to look."
)

@Composable
private fun Reader(reference: Boolean, effect: Transition) {
    var ordinary by remember { mutableStateOf(reference) }
    var currentPage by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val motion = remember(effect) { ResidentMotion(effect) { ordinary = true } }
    var night by remember { mutableStateOf(false) }
    val paper = if (night) Ink else Paper
    CompositionLocalProvider(LocalInk provides if (night) Paper else Ink) {
        Column(Modifier.fillMaxSize().background(paper).systemBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(22.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Label("COMPOSE CONTENT")
                Label("0${currentPage + 1}  /  04")
            }
            val bounds = Modifier.weight(1f).fillMaxWidth()
            if (ordinary) {
                Box(bounds) { Leaf(currentPage, paper) }
            } else {
                ResidentViewport(currentPage, titles.size, motion, bounds) { page -> Leaf(page, paper) }
            }
            Row(Modifier.fillMaxWidth().height(72.dp), verticalAlignment = Alignment.CenterVertically) {
                listOf("Previous", if (night) "Day" else "Night", "Next").forEachIndexed { i, title ->
                    Box(Modifier.weight(1f).fillMaxHeight().clickable {
                        if (i == 1) night = !night
                        else {
                            val target = currentPage + i - 1
                            if (target in titles.indices) scope.launch {
                                if (!ordinary) motion.animateTo(target, 400)
                                currentPage = target
                            }
                        }
                    }, contentAlignment = Alignment.Center) { Label(title) }
                }
            }
        }
    }
}

@Composable
private fun Label(text: String) {
    BasicText(text, style = TextStyle(color = LocalInk.current, fontSize = 14.sp,
        fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp))
}

@Composable
private fun Leaf(page: Int, paper: Color) {
    val ink = LocalInk.current
    Column(Modifier.fillMaxSize().background(paper).padding(32.dp)) {
        Spacer(Modifier.height(48.dp))
        Label("FIELD NOTES    /    0${page + 1}")
        Spacer(Modifier.height(16.dp))
        BasicText(titles[page], style = TextStyle(color = ink, fontFamily = FontFamily.Serif, fontSize = 38.sp))
        Spacer(Modifier.height(28.dp))
        Box(Modifier.width(56.dp).height(3.dp).background(Color(0xffc15b39)))
        Spacer(Modifier.height(28.dp))
        BasicText(paragraphs[page], style = TextStyle(color = ink, fontFamily = FontFamily.Serif,
            fontSize = 23.sp, lineHeight = 34.sp))
    }
}
