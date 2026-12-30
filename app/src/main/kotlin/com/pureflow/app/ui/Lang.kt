package com.pureflow.app.ui

import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit

enum class Lang(val label: String) { ENGLISH("English"), MALAYALAM("മലയാളം") }

val LocalLang = staticCompositionLocalOf { Lang.ENGLISH }

/**
 * Every text of these pages goes through here, because a function of this package wins over the
 * library's own Text. In Malayalam it is looked up in [Malayalam]; what is not there, such as names, stays as it is.
 */
@Composable
fun Text(
    text: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified, fontSize: TextUnit = TextUnit.Unspecified, fontWeight: FontWeight? = null,
    textAlign: TextAlign? = null, overflow: TextOverflow = TextOverflow.Clip, maxLines: Int = Int.MAX_VALUE, style: TextStyle = LocalTextStyle.current,
) = PlainText(tr(text), modifier, color, fontSize, fontWeight, textAlign, overflow, maxLines, style)

/** For what people wrote themselves, which is never translated. */
@Composable
fun PlainText(
    text: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified, fontSize: TextUnit = TextUnit.Unspecified, fontWeight: FontWeight? = null,
    textAlign: TextAlign? = null, overflow: TextOverflow = TextOverflow.Clip, maxLines: Int = Int.MAX_VALUE, style: TextStyle = LocalTextStyle.current,
) = androidx.compose.material3.Text(text, modifier, color, fontSize = fontSize, fontWeight = fontWeight, textAlign = textAlign, overflow = overflow, maxLines = maxLines, style = style)

@Composable
fun tr(text: String): String = translate(LocalLang.current, text)

fun translate(lang: Lang, text: String): String = if (lang == Lang.ENGLISH) text else Malayalam.of(text)
