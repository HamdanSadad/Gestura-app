package com.airscroll.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.MicNone
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TutorialScreen(
    onNavigateBack: () -> Unit,
    onOpenGestureCamera: () -> Unit,
    onOpenVoiceControl: () -> Unit
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Tutorial Penggunaan",
                        style = MaterialTheme.typography.titleLarge
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = "Kembali"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Welcome Banner
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = Color.Transparent
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.linearGradient(
                                colors = listOf(
                                    Color(0xFF5B21B6),
                                    Color(0xFF3B82F6)
                                )
                            ),
                            shape = RoundedCornerShape(22.dp)
                        )
                        .padding(20.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Panduan Cepat Gestura",
                            style = MaterialTheme.typography.titleLarge,
                            color = Color.White
                        )
                        Text(
                            text = "Ikuti 5 langkah singkat berikut agar deteksi gestur tangan dan kontrol suara berjalan akurat dan konsisten di TikTok, Reels, maupun Shorts.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFE0E7FF)
                        )
                    }
                }
            }

            TutorialStepCard(
                stepNumber = "1",
                title = "Aktifkan 3 Izin Wajib",
                body = "Berikan izin Kamera, Overlay, dan Aksesibilitas di halaman utama. Khusus HP Samsung (Android 13–17), jika Aksesibilitas terkena 'Setelan dibatasi': buka Pengaturan HP \u2192 Aplikasi \u2192 Gestura \u2192 ketuk titik tiga (\u22EE) di pojok kanan atas \u2192 Izinkan setelan terbatas, lalu aktifkan Gestura Touch Control."
            )

            TutorialStepCard(
                stepNumber = "2",
                title = "Aturan 1 Jari Terbuka & 4 Jari Tertutup",
                body = "\u2022 Gestur hanya merespons jika 1 jari telunjuk terbuka dan 4 jari lainnya (jempol, tengah, manis, kelingking) tertutup rapat — sehingga tangan terbuka biasa tidak akan salah scroll.\n" +
                    "\u2022 Cukup gerakkan jari telunjuk saja ke atas (Swipe Up) atau ke bawah (Swipe Down), tidak perlu mengayunkan seluruh tangan.\n" +
                    "\u2022 Letakkan HP di jarak 30\u201360 cm dengan pencahayaan cukup."
            )

            TutorialStepCard(
                stepNumber = "3",
                title = "Uji Live Tracking & Ganti Aksi Gestur Jari",
                body = "Buka menu Gestur Jari & Tracking untuk melihat cincin target tepat di ujung jari telunjuk Anda secara real-time. Pastikan status berubah menjadi '1 Jari Aktif \u2022 Siap Scroll'. Anda juga bisa mengganti aksi setiap gerakan jari sesuai keinginan.",
                actionContent = {
                    Button(
                        onClick = onOpenGestureCamera,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.CameraAlt,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = "Buka Gestur Jari & Tracking")
                    }
                }
            )

            TutorialStepCard(
                stepNumber = "4",
                title = "Kontrol Suara & Suara Tambahan Kustom",
                body = "Buka menu Kontrol Suara untuk mengendalikan video memakai ucapan ('Next', 'Back', 'Pause', 'Kanan', 'Kiri') atau tambahkan kata perintah sendiri. Gunakan tombol 'Mulai Uji Suara' atau 'Uji Sekali' untuk mengecek mikrofon langsung di dalam aplikasi sebelum pindah ke TikTok/Reels.",
                actionContent = {
                    FilledTonalButton(
                        onClick = onOpenVoiceControl,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.MicNone,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = "Buka Kontrol Suara")
                    }
                }
            )

            TutorialStepCard(
                stepNumber = "5",
                title = "Kontrol Cepat & Hemat Baterai",
                body = "\u2022 Tarik panel notifikasi untuk Jeda, Lanjutkan, atau Stop tanpa perlu membuka aplikasi.\n" +
                    "\u2022 Indikator kapsul di pojok layar bisa digeser ke mana saja: biru redup = menunggu (hemat baterai), hijau = tangan terdeteksi, berkedip = gestur terkirim.\n" +
                    "\u2022 Kamera otomatis berhenti saat layar mati atau saat Anda membuka kamera lain."
            )

            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Gestura \u2022 hamdan dev",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp)
            )
        }
    }
}

@Composable
private fun TutorialStepCard(
    stepNumber: String,
    title: String,
    body: String,
    actionContent: (@Composable () -> Unit)? = null
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stepNumber,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (actionContent != null) {
                Spacer(modifier = Modifier.height(2.dp))
                actionContent()
            }
        }
    }
}
