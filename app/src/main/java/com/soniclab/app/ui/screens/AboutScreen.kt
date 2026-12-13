/*
 * Copyright 2026 soe1hom-arch
 * SPDX-License-Identifier: Apache-2.0
 */

package com.soniclab.app.ui.screens

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Coffee
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Copyright
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.soniclab.app.BuildConfig
import com.soniclab.app.R
import com.soniclab.app.ui.theme.CyanAccent

private const val REPOSITORY_URL = "https://github.com/soe1hom-arch/soniclab"
private const val DEVELOPER_URL = "https://github.com/soe1hom-arch"
private const val DONATE_URL = "https://github.com/soe1hom-arch/soniclab/blob/main/DONATE.md"
private const val ISSUES_URL = "https://github.com/soe1hom-arch/soniclab/issues"
private const val LICENSE_URL = "https://github.com/soe1hom-arch/soniclab/blob/main/LICENSE"

private val AboutViolet = Color(0xFF8E7CFF)

private const val APACHE_2_SUMMARY = """Apache License, Version 2.0
Copyright 2026 soe1hom-arch

Licensed under the Apache License, Version 2.0 (the "License");
you may not use this file except in compliance with the License.
You may obtain a copy of the License at

    http://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing, software
distributed under the License is distributed on an "AS IS" BASIS,
WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
See the License for the specific language governing permissions and
limitations under the License.

Ringkasan utama Apache-2.0:
- Diizinkan menggunakan, memodifikasi, dan mendistribusikan kode sumber maupun hasil kompilasi (termasuk untuk keperluan komersial).
- Sertakan salinan lisensi Apache-2.0 serta pemberitahuan hak cipta/atribusi pada distribusi atau karya turunan.
- Perubahan pada file yang dimodifikasi perlu ditandai secara jelas.
- Disediakan apa adanya ("AS IS") tanpa jaminan atau garansi."""

@Composable
fun AboutScreen(onBack: () -> Unit, onOpenLicenses: () -> Unit = {}) {
    val context = LocalContext.current
    var showAppLicenseDialog by remember { mutableStateOf(false) }

    if (showAppLicenseDialog) {
        AlertDialog(
            onDismissRequest = { showAppLicenseDialog = false },
            title = {
                Text(
                    "Lisensi Aplikasi (Apache-2.0)",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Text(
                    text = APACHE_2_SUMMARY,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Light,
                        fontStyle = FontStyle.Italic,
                        fontSize = 11.5.sp,
                        lineHeight = 17.sp
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp)
                        .verticalScroll(rememberScrollState())
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showAppLicenseDialog = false
                        openUrl(context, LICENSE_URL)
                    }
                ) {
                    Text("Buka di GitHub")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAppLicenseDialog = false }) {
                    Text("Tutup")
                }
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Kembali",
                    tint = MaterialTheme.colorScheme.onBackground
                )
            }
            Text(
                "Tentang Aplikasi",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onBackground
            )
        }

        HeroSection()

        AboutSection("FITUR UNGGULAN") {
            AboutRow(
                Icons.Rounded.GraphicEq,
                "Pemutar & DSP real-time",
                "Pemutaran lokal, equalizer, tone, reverb, dan efek spasial"
            )
            AboutRow(
                Icons.Rounded.Tune,
                "Toolkit audio",
                "Analisis, normalisasi, pitch/tempo, dan vocal remover stereo"
            )
            AboutRow(
                Icons.Rounded.Security,
                "Privasi & pemrosesan lokal",
                "Aplikasi tidak meminta izin internet; audio diproses di perangkat"
            )
        }

        AboutSection("INFORMASI APLIKASI") {
            AboutRow(
                Icons.Rounded.Description,
                "Lisensi aplikasi",
                "Apache License 2.0 — kode sumber terbuka",
                onClick = { showAppLicenseDialog = true }
            )
            AboutRow(
                Icons.Rounded.Copyright,
                "Lisensi pihak ketiga",
                "Lihat lisensi dan atribusi tiap komponen",
                onClick = onOpenLicenses
            )
            AboutRow(
                null,
                "Kode sumber",
                "github.com/soe1hom-arch/soniclab",
                iconResource = R.drawable.ic_github,
                external = true,
                onClick = { openUrl(context, REPOSITORY_URL) }
            )
            AboutRow(
                Icons.Rounded.BugReport,
                "Laporkan masalah",
                "Buka halaman Issues di GitHub",
                external = true,
                onClick = { openUrl(context, ISSUES_URL) }
            )
            AboutRow(
                Icons.Rounded.Share,
                "Bagikan aplikasi",
                "Kirim tautan SonicLab ke teman",
                onClick = { shareApp(context) }
            )
            AboutRow(
                Icons.Rounded.ContentCopy,
                "Salin info build",
                "Versi aplikasi dan perangkat, berguna untuk laporan masalah",
                onClick = { copyBuildInfo(context) }
            )
        }

        AboutSection("TENTANG DEVELOPER") {
            DeveloperProfile(
                onOpenProfile = { openUrl(context, DEVELOPER_URL) },
                onDonate = { openUrl(context, DONATE_URL) }
            )
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun HeroSection() {
    val logoShape = RoundedCornerShape(26.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    listOf(CyanAccent.copy(alpha = 0.14f), Color.Transparent)
                )
            )
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(contentAlignment = Alignment.Center) {
                Box(
                    modifier = Modifier
                        .size(150.dp)
                        .background(
                            Brush.radialGradient(
                                listOf(CyanAccent.copy(alpha = 0.30f), Color.Transparent)
                            ),
                            CircleShape
                        )
                )
                Box(
                    modifier = Modifier
                        .size(88.dp)
                        .clip(logoShape)
                        .background(MaterialTheme.colorScheme.primaryContainer)
                        .border(1.dp, CyanAccent.copy(alpha = 0.4f), logoShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painterResource(R.drawable.ic_launcher_foreground),
                        contentDescription = "Logo SonicLab",
                        modifier = Modifier.size(74.dp),
                        tint = Color.Unspecified
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = CircleShape) {
                Text(
                    "AUDIO, REFINED",
                    style = MaterialTheme.typography.labelSmall,
                    color = CyanAccent,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "SonicLab",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground
            )
            Spacer(Modifier.height(4.dp))
            Surface(
                color = CyanAccent.copy(alpha = 0.12f),
                shape = CircleShape
            ) {
                Text(
                    "Versi " + BuildConfig.VERSION_NAME + " · Build " + BuildConfig.VERSION_CODE,
                    style = MaterialTheme.typography.labelMedium,
                    color = CyanAccent,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                )
            }
            Spacer(Modifier.height(12.dp))
            Text(
                "Musik lokal. Kendali suara yang lebih personal.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onBackground,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "Pemutar musik dan toolkit audio yang dirancang untuk bekerja langsung di perangkat Anda.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun AboutSection(title: String, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(24.dp)
    val surfaceVariant = MaterialTheme.colorScheme.surfaceVariant
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    listOf(surfaceVariant.copy(alpha = 0.5f), surfaceVariant.copy(alpha = 0.25f))
                )
            )
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f), shape)
            .padding(vertical = 14.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(width = 4.dp, height = 14.dp)
                    .clip(CircleShape)
                    .background(CyanAccent)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                title,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = CyanAccent
            )
        }
        HorizontalDivider(
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 6.dp),
            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)
        )
        content()
    }
}

@Composable
private fun AboutRow(
    icon: ImageVector?,
    title: String,
    subtitle: String = "",
    iconResource: Int? = null,
    external: Boolean = false,
    onClick: (() -> Unit)? = null
) {
    val rowContent: @Composable RowScope.() -> Unit = {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(CyanAccent.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            if (iconResource != null) {
                Icon(
                    painterResource(iconResource),
                    contentDescription = null,
                    tint = githubIconColor(),
                    modifier = Modifier.size(20.dp)
                )
            } else if (icon != null) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = CyanAccent,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 4.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (subtitle.isNotEmpty()) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (onClick != null) {
            Icon(
                if (external) Icons.Rounded.OpenInNew else Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
        }
    }

    if (onClick != null) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = 18.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = rowContent
        )
    } else {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = rowContent
        )
    }
}

@Composable
private fun DeveloperProfile(onOpenProfile: () -> Unit, onDonate: () -> Unit) {
    Column(Modifier.padding(horizontal = 18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(Brush.linearGradient(listOf(CyanAccent, AboutViolet))),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "L",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            }
            Column(Modifier.padding(start = 14.dp)) {
                Text(
                    "LuckyMan",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    "@soe1hom-arch",
                    style = MaterialTheme.typography.bodyMedium,
                    color = CyanAccent
                )
                Text(
                    "Hobbyist Developer · Android & Open Source",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Text(
            "SonicLab adalah proyek independen untuk menghadirkan pemutar musik dan alat audio " +
                "yang praktis, dengan fokus pada pemrosesan lokal. Masukan dan laporan masalah " +
                "dapat disampaikan melalui repositori GitHub.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 14.dp, bottom = 12.dp)
        )
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = onOpenProfile, modifier = Modifier.fillMaxWidth()) {
                Icon(
                    painterResource(R.drawable.ic_github),
                    contentDescription = null,
                    tint = githubIconColor(),
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text("Profil GitHub")
                Spacer(Modifier.width(8.dp))
                Icon(Icons.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
            }
            FilledTonalButton(onClick = onDonate, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.Coffee, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Dukung pengembang")
                Spacer(Modifier.width(8.dp))
                Icon(Icons.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
            }
        }
        Text(
            "Dukungan bersifat sukarela dan tidak membuka fitur berbayar.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp, bottom = 4.dp)
        )
    }
}

@Composable
private fun githubIconColor(): Color =
    if (MaterialTheme.colorScheme.surface.luminance() > 0.5f) Color.Black else Color.White

private fun openUrl(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "Tidak ada aplikasi untuk membuka tautan", Toast.LENGTH_SHORT).show()
    }
}

private fun shareApp(context: Context) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(
            Intent.EXTRA_TEXT,
            "SonicLab — pemutar musik lokal dengan DSP real-time. " + REPOSITORY_URL
        )
    }
    try {
        context.startActivity(Intent.createChooser(send, "Bagikan SonicLab"))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "Tidak ada aplikasi untuk berbagi", Toast.LENGTH_SHORT).show()
    }
}

private fun buildInfoText(): String = listOf(
    "SonicLab " + BuildConfig.VERSION_NAME + " (build " + BuildConfig.VERSION_CODE + ")",
    "Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")",
    "Perangkat: " + Build.MANUFACTURER + " " + Build.MODEL
).joinToString(System.lineSeparator())

private fun copyBuildInfo(context: Context) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    if (clipboard == null) {
        Toast.makeText(context, "Papan klip tidak tersedia", Toast.LENGTH_SHORT).show()
        return
    }
    clipboard.setPrimaryClip(ClipData.newPlainText("SonicLab", buildInfoText()))
    Toast.makeText(context, "Info build disalin", Toast.LENGTH_SHORT).show()
}
