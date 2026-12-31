package com.keyvoice.ime.ime.ui

import android.content.Context
import android.graphics.Paint
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val categories = listOf(
    Triple("😀", "顔", "😀 😃 😄 😁 😆 😅 🤣 😂 🙂 🙃 😉 😊 😇 🥰 😍 🤩 😘 😗 😚 😙 🥲 😋 😛 😜 🤪 😝 🤑 🤗 🤭 🤫 🤔 🤐 🤨 😐 😑 😶 😏 😒 🙄 😬 🤥 😌 😔 😪 🤤 😴 😷 🤒 🤕 🤢 🤮 🤧 🥵 🥶 🥴 😵 🤯 🤠 🥳 🥸 😎 🤓 🧐 😕 😟 🙁 😮 😯 😲 😳 🥺 😦 😧 😨 😰 😥 😢 😭 😱 😖 😣 😞 😓 😩 😫 🥱 😤 😡 😠 🤬 😈 👿 💀 💩 🤡 👻 👽 🤖"),
    Triple("👍", "手と人", "👍 👎 👌 🤌 🤏 ✌️ 🤞 🤟 🤘 🤙 👈 👉 👆 👇 ☝️ ✋ 🤚 🖐️ 🖖 👋 🤝 🙏 👏 🙌 👐 🤲 💪 ✊ 👊 🤛 🤜 ✍️ 💅 🤳 👀 👁️ 👅 👄 🧠 🙇 🙋 🙆 🙅 🤷 🤦 💁 🙎 🙍 🧘 🏃 🚶 👶 🧒 👦 👧 🧑 👨 👩 🧓 👴 👵"),
    Triple("❤️", "記号", "❤️ 🧡 💛 💚 💙 💜 🖤 🤍 🤎 💔 ❣️ 💕 💞 💓 💗 💖 💘 💝 💯 💢 💥 💫 💦 💨 💬 💭 💤 ✨ ⭐ 🌟 🔥 🎉 🎊 ✅ ☑️ ✔️ ❌ ⭕ ❗ ❓ ‼️ ⁉️ ⚠️ 🚫 🔴 🟠 🟡 🟢 🔵 🟣 ⚫ ⚪ ➡️ ⬅️ ⬆️ ⬇️ 🔄 🆗 🆕 🈁 🉐 ㊗️ ㊙️ 🎵 🎶"),
    Triple("🐶", "自然", "🐶 🐱 🐭 🐹 🐰 🦊 🐻 🐼 🐨 🐯 🦁 🐮 🐷 🐸 🐵 🙈 🙉 🙊 🐔 🐧 🐦 🐤 🦆 🦅 🦉 🐺 🐗 🐴 🦄 🐝 🐛 🦋 🐌 🐞 🐢 🐍 🐙 🦑 🦀 🐠 🐟 🐬 🐳 🐋 🦈 🌸 💐 🌷 🌹 🌺 🌻 🌼 🌱 🌿 ☘️ 🍀 🍁 🍂 🍃 🌵 🌴 🌲 🌳 🌞 🌝 🌙 🌈 ☀️ ⛅ ☁️ 🌧️ ⛈️ ❄️ ⛄ 🌊"),
    Triple("🍣", "食べ物", "🍎 🍐 🍊 🍋 🍌 🍉 🍇 🍓 🫐 🍈 🍒 🍑 🥭 🍍 🥥 🥝 🍅 🍆 🥑 🥦 🥒 🌽 🥕 🧄 🧅 🥔 🍠 🥐 🍞 🥖 🧀 🥚 🍳 🥞 🥓 🥩 🍗 🍖 🌭 🍔 🍟 🍕 🥪 🌮 🌯 🥗 🍝 🍜 🍲 🍛 🍣 🍱 🥟 🍤 🍙 🍚 🍘 🍥 🍢 🍡 🍧 🍨 🍦 🥧 🧁 🍰 🎂 🍮 🍭 🍬 🍫 🍿 🍩 🍪 ☕ 🍵 🍶 🍺 🍻 🥂 🍷 🥃 🍸 🥤"),
    Triple("🚗", "活動と物", "⚽ 🏀 🏈 ⚾ 🎾 🏐 🏓 🏸 🥊 🎣 🎽 🎿 🏆 🥇 🥈 🥉 🎮 🎲 🎯 🎳 🎨 🎬 🎤 🎧 🎸 🎹 🚗 🚕 🚙 🚌 🚓 🚑 🚒 🚚 🚲 🛵 🏍️ 🚄 🚅 🚆 🚇 🚉 ✈️ 🚀 🚢 ⛵ 🏠 🏢 🏥 🏫 🏪 🗼 ⛩️ 🗻 📱 💻 ⌨️ 🖥️ 🖨️ 📷 📹 📺 📻 ⏰ ⌚ 📅 📌 📎 ✂️ 📝 ✏️ 📚 📖 💰 💳 💴 📧 📩 📦 🔑 🔒 💡 🔋 🔌 🎁 🎈 👓 👔 👕 👖 👗 👟 👜 🎒 ☂️"),
)

private const val PREFS = "keyvoice_emoji"
private const val RECENT = "recent"

private fun recentEmoji(context: Context) =
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(RECENT, "").orEmpty()
        .split(' ').filter { it.isNotEmpty() }

private fun remember(context: Context, emoji: String) {
    val next = (listOf(emoji) + recentEmoji(context)).distinct().take(32)
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(RECENT, next.joinToString(" ")).apply()
}

/** キーの上に重ねて表示する絵文字一覧。最近使ったものを先頭のタブに出す。 */
@Composable
fun EmojiPanel(onPick: (String) -> Unit, onBackspace: () -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val colors = KeyVoiceColors
    val context = LocalContext.current
    // 開いている間は並びを固定し、続けて押しても位置がずれないようにする。
    val recent = remember { recentEmoji(context) }
    var selected by remember { mutableStateOf(if (recent.isEmpty()) 0 else -1) }
    val items = remember(selected) {
        val paint = Paint()
        if (selected < 0) recent else categories[selected].third.split(' ').filter(paint::hasGlyph)
    }
    Column(modifier.background(colors.background).pointerInput(Unit) { detectTapGestures {} }) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween) {
            Box(Modifier.size(38.dp).clip(CircleShape).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "キーボードに戻る", Modifier.size(20.dp), tint = colors.textPrimary)
            }
            Tab("🕘", "最近使った絵文字", selected < 0) { selected = -1 }
            categories.forEachIndexed { index, (icon, label, _) ->
                Tab(icon, label, selected == index) { selected = index }
            }
            Box(Modifier.size(38.dp).clip(CircleShape).clickable(onClick = onBackspace), contentAlignment = Alignment.Center) {
                Icon(Icons.AutoMirrored.Rounded.Backspace, "1文字削除", Modifier.size(20.dp), tint = colors.textPrimary)
            }
        }
        if (items.isEmpty()) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Text("使った絵文字がここに並びます", color = colors.hintText, fontSize = 13.sp)
            }
        } else {
            LazyVerticalGrid(GridCells.Adaptive(44.dp), Modifier.fillMaxWidth().weight(1f)) {
                items(items) { emoji ->
                    Box(Modifier.height(44.dp).clickable { remember(context, emoji); onPick(emoji) },
                        contentAlignment = Alignment.Center) {
                        Text(emoji, fontSize = 26.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun Tab(icon: String, label: String, active: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(34.dp).clip(RoundedCornerShape(10.dp))
            .background(if (active) KeyVoiceColors.primaryContainer else androidx.compose.ui.graphics.Color.Transparent)
            .clickable(onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Text(icon, fontSize = 18.sp) }
}
