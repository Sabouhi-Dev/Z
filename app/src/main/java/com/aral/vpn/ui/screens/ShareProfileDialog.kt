package com.aral.vpn.ui.screens

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.asImageBitmap
import com.aral.vpn.R
import com.aral.vpn.core.ConfigParser
import com.aral.vpn.core.ProxyProfile
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter

/**
 * Shows a config as a scannable QR code plus its share link, so a server can be
 * moved to another device or client without retyping it.
 */
@Composable
fun ShareProfileDialog(profile: ProxyProfile, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val link = remember(profile.id) { ConfigParser.toShareLink(profile) }
    val qr = remember(link) { link?.let { runCatching { generateQr(it) }.getOrNull() } }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(profile.name) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                if (qr != null) {
                    Image(
                        bitmap = qr.asImageBitmap(),
                        contentDescription = stringResource(R.string.share_qr),
                        modifier = Modifier.size(220.dp)
                    )
                    Spacer(Modifier.height(12.dp))
                }
                if (link != null) {
                    Text(
                        text = link,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis
                    )
                } else {
                    Text(
                        text = stringResource(R.string.share_unavailable),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = link != null,
                onClick = {
                    link?.let { clipboard.setText(AnnotatedString(it)) }
                    onDismiss()
                }
            ) {
                Text(stringResource(R.string.copy_link))
            }
        },
        dismissButton = {
            TextButton(
                enabled = link != null,
                onClick = {
                    link?.let { shareLink(context, profile.name, it) }
                    onDismiss()
                }
            ) {
                Text(stringResource(R.string.share))
            }
        }
    )
}

private fun shareLink(context: Context, name: String, link: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, name)
        putExtra(Intent.EXTRA_TEXT, link)
    }
    runCatching {
        context.startActivity(
            Intent.createChooser(send, context.getString(R.string.share))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}

/** Renders [text] as a square QR bitmap (pure zxing core, no network). */
private fun generateQr(text: String, size: Int = 560): Bitmap {
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size)
    val pixels = IntArray(size * size)
    for (y in 0 until size) {
        val row = y * size
        for (x in 0 until size) {
            pixels[row + x] = if (matrix.get(x, y)) {
                android.graphics.Color.BLACK
            } else {
                android.graphics.Color.WHITE
            }
        }
    }
    return Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).apply {
        setPixels(pixels, 0, size, 0, 0, size, size)
    }
}
