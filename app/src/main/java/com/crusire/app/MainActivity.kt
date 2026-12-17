package com.crusire.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.MutableData
import com.google.firebase.database.ServerValue
import com.google.firebase.database.Transaction
import com.google.firebase.database.ValueEventListener
import com.google.firebase.functions.FirebaseFunctions
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val DB_URL = "https://causeire-943c5-default-rtdb.asia-southeast1.firebasedatabase.app"
private const val FUNCTIONS_REGION = "asia-southeast1"
private val Background = Color(0xFF0B0D12)
private val Surface = Color(0xFF151922)
private val Accent = Color(0xFF8B5CF6)
private val PermissionLabels = linkedMapOf(
    "user_management" to "User management",
    "chat_moderation" to "Chat moderation",
    "reports" to "Reports",
    "analytics" to "Analytics",
    "app_settings" to "App settings"
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Accent, background = Background, surface = Surface)) {
                val auth = remember { FirebaseAuth.getInstance() }
                val db = remember { FirebaseDatabase.getInstance(DB_URL) }
                var user by remember { mutableStateOf(auth.currentUser) }
                if (FirebaseApp.getApps(this).isEmpty()) {
                    Box(Modifier.fillMaxSize().background(Background), contentAlignment = Alignment.Center) {
                        Text("Firebase is not initialized. Check google-services.json.", color = Color(0xFFFF87171))
                    }
                } else if (user == null) {
                    AuthScreen(auth, db) { user = auth.currentUser }
                } else {
                    val signedInUser = user!!
                    CrusireMainScaffold(
                        currentUserId = signedInUser.uid,
                        activeChatId = null,
                        onOpenChat = { _ -> }
                    ) { _ ->
                        CrusireHomeApp(db, signedInUser) {
                            auth.signOut()
                            user = null
                        }
                    }
                }
            }
        }
    }
}
