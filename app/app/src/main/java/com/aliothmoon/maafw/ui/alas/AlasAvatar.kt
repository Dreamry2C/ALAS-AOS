package com.aliothmoon.maafw.ui.alas

import android.graphics.BitmapFactory
import android.util.Xml
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.aliothmoon.maafw.MaaDispatchers
import com.aliothmoon.maafw.R
import com.aliothmoon.maafw.proot.StartupChecklistState
import com.aliothmoon.maafw.proot.StartupStep
import com.aliothmoon.maafw.proot.StepStatus
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.util.Base64

@Composable
internal fun rememberAlasAvatar(startup: StartupChecklistState): Painter? {
    val context = LocalContext.current
    val fallback = painterResource(R.drawable.alas_default_avatar)
    // Both initial checkout and a source update can replace the repository icon.
    val revision = startup.steps.lastOrNull {
        it.status == StepStatus.DONE && (it.step == StartupStep.RESTORE || it.step == StartupStep.UPDATE)
    }?.step
    val avatar by produceState<Painter?>(null, revision) {
        value = withContext(MaaDispatchers.IO) {
            readAvatar(File(context.filesDir, "rootfs/opt/alas/assets/gui/icon/alas.svg"))
        }?.let { BitmapPainter(it) } ?: fallback
    }
    return avatar
}

@Composable
internal fun AlasAvatar(avatar: Painter?) {
    val frame = Modifier.size(52.dp)
        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
        .clip(CircleShape)
    if (avatar == null) {
        Spacer(frame)
        return
    }
    Image(
        painter = avatar,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = frame,
    )
}

// Extract only the embedded raster image. Never render repository markup or load external URLs.
private fun readAvatar(file: File): ImageBitmap? = runCatching {
    if (file.length() !in 1..1_048_576L || !file.isFile) return null
    val xml = Xml.newPullParser()
    val data = file.inputStream().buffered().use { stream ->
        xml.setInput(stream, null)
        while (xml.next() != XmlPullParser.END_DOCUMENT) {
            if (xml.eventType != XmlPullParser.START_TAG || xml.name != "image") continue
            val href = xml.getAttributeValue("http://www.w3.org/1999/xlink", "href")
                ?: xml.getAttributeValue(null, "href") ?: continue
            return@use embeddedAvatarBytes(href)
        }
        null
    } ?: return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
    if (bounds.outWidth !in 1..1024 || bounds.outHeight !in 1..1024) return null
    BitmapFactory.decodeByteArray(data, 0, data.size)?.asImageBitmap()
}.getOrNull()

internal fun embeddedAvatarBytes(href: String): ByteArray? {
    // Some ALAS forks use the nonstandard img/png MIME type.
    return when (href.substringBefore(',')) {
        "data:image/png;base64", "data:img/png;base64", "data:image/jpeg;base64", "data:image/webp;base64" ->
            runCatching {
                Base64.getDecoder().decode(href.substringAfter(',', "").filterNot(Char::isWhitespace))
            }.getOrNull()?.takeIf { it.isNotEmpty() }
        else -> null
    }
}
