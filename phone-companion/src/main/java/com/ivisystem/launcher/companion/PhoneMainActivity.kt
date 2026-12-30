package com.ivisystem.launcher.companion

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat

class PhoneMainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = Color(0xFF0B0D10),
                    surface = Color(0xFF13161B),
                    primary = Color(0xFFF59E0B),
                    onPrimary = Color(0xFF0B0D10),
                    onBackground = Color(0xFFF4F5F7),
                    onSurface = Color(0xFFF4F5F7)
                )
            ) {
                PhoneCompanionScreen()
            }
        }
    }
}

@Composable
private fun PhoneCompanionScreen() {
    val context = LocalContext.current
    var wsUrl by remember { mutableStateOf(PhoneSyncListenerService.currentWsUrl.value) }
    var room by remember { mutableStateOf(PhoneSyncListenerService.currentRoom.value) }
    val status by PhoneSyncListenerService.lastStatus.collectAsState()
    val track by PhoneSyncListenerService.lastTrack.collectAsState()
    val isConnected by PhoneSyncListenerService.isConnected.collectAsState()
    val gpsActive by PhoneSyncListenerService.gpsActive.collectAsState()
    val speedKmh by PhoneSyncListenerService.currentSpeedKmh.collectAsState()

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            PhoneSyncListenerService.startGps(context)
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFF0B0D10)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                "IVI-SYSTEM 手機同步小幫手",
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
            Text(
                "同步目標：神盾 (${BuildConfig.SPEEDCAM_PKG}) + YT Music Advanced (${BuildConfig.YTMUSIC_PKG})",
                fontSize = 12.sp,
                color = Color(0xFF94A3B8)
            )

            // Live Status Card
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFF13161B))
                    .border(
                        1.dp,
                        if (isConnected) Color(0x6610B981) else Color(0x26FFFFFF),
                        RoundedCornerShape(16.dp)
                    )
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = if (isConnected) "連線狀態：已連線車機" else "連線狀態：尚未連線",
                    fontWeight = FontWeight.SemiBold,
                    color = if (isConnected) Color(0xFF34D399) else Color(0xFFFBBF24)
                )
                Text("訊息：$status", fontSize = 12.sp, color = Color(0xFFE2E8F0))
                Text("GPS 時速：$speedKmh km/h（${if (gpsActive) "推播中" else "未開啟"}）", fontSize = 12.sp, color = Color(0xFFCBD5E1))
                Text("目前曲目：$track", fontSize = 12.sp, color = Color(0xFFCBD5E1))
            }

            OutlinedTextField(
                value = wsUrl,
                onValueChange = {
                    wsUrl = it
                    PhoneSyncListenerService.currentWsUrl.value = it
                },
                label = { Text("車機畫面顯示的 WebSocket 位址") },
                placeholder = { Text("ws://192.168.43.xxx:8765/ws") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = room,
                onValueChange = {
                    val upper = it.uppercase()
                    room = upper
                    PhoneSyncListenerService.currentRoom.value = upper
                },
                label = { Text("配對碼 (Room)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedButton(
                onClick = {
                    context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                },
                modifier = Modifier.fillMaxWidth().height(48.dp)
            ) {
                Text("1. 授權讀取神盾與 YT Music 通知")
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = {
                        PhoneSyncListenerService.connectNow(wsUrl, room)
                    },
                    modifier = Modifier.weight(1f).height(50.dp)
                ) {
                    Text(if (isConnected) "2. 重新連線車機" else "2. 立即連線車機")
                }
                if (isConnected) {
                    OutlinedButton(
                        onClick = { PhoneSyncListenerService.disconnect() },
                        modifier = Modifier.height(50.dp)
                    ) {
                        Text("斷開")
                    }
                }
            }

            Button(
                onClick = {
                    if (gpsActive) {
                        PhoneSyncListenerService.stopGps()
                    } else {
                        val hasPerm = ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.ACCESS_FINE_LOCATION
                        ) == PackageManager.PERMISSION_GRANTED
                        if (hasPerm) {
                            PhoneSyncListenerService.startGps(context)
                        } else {
                            locationPermissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                        }
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (gpsActive) Color(0xFFDC2626) else Color(0xFF2563EB),
                    contentColor = Color.White
                ),
                modifier = Modifier.fillMaxWidth().height(48.dp)
            ) {
                Text(if (gpsActive) "3. 停止 GPS 車速推播" else "3. 開啟 GPS 車速推播")
            }

            OutlinedButton(
                onClick = { PhoneSyncListenerService.sendTestAlert() },
                modifier = Modifier.fillMaxWidth().height(46.dp)
            ) {
                Text("測試推送神盾測速警示（含語音）")
            }

            Text(
                "使用方式：先開啟手機熱點，讓車機連上手機熱點；接著把車機主畫面左下顯示的 ws://192.168.x.x:8765/ws 填到上方欄位，按下「立即連線車機」即可離線同步。",
                fontSize = 12.sp,
                color = Color(0xFF94A3B8)
            )
        }
    }
}
