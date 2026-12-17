package com.crusire.app

import android.Manifest
import android.app.Activity
import android.content.ContentResolver
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Base64
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.OAuthProvider
import com.google.firebase.auth.PhoneAuthOptions
import com.google.firebase.auth.PhoneAuthProvider
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ServerValue
import com.google.firebase.database.ValueEventListener
import com.google.firebase.messaging.FirebaseMessaging
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val DB_URL = "https://causeire-943c5-default-rtdb.asia-southeast1.firebasedatabase.app"
private val BANNED_WORDS = setOf("abuse", "harassment", "threat")

private fun Modifier.liquidGlass(shape: RoundedCornerShape = RoundedCornerShape(22.dp)): Modifier =
    clip(shape)
        .background(
            Brush.linearGradient(
                listOf(Color(0xDD202B42), Color(0xCC171E30), Color(0xBB292642))
            )
        )
        .border(
            1.dp,
            Brush.linearGradient(
                listOf(Color(0x88FFFFFF), Color(0x448BF6FF), Color(0x668B5CF6))
            ),
            shape
        )

data class ChatContact(
    val uid: String,
    val email: String,
    val lastMessage: String,
    val isGroup: Boolean = false
)
private data class DirectMessage(
    val id: String,
    val senderUid: String,
    val senderEmail: String,
    val text: String,
    val timestamp: Long,
    val photoBase64: String? = null,
    val readBy: Set<String> = emptySet()
)
private data class UserProfile(
    val uid: String,
    val email: String,
    val role: String,
    val displayName: String = "",
    val photoBase64: String? = null
)
private data class RuleViolation(
    val id: String,
    val actorEmail: String,
    val reason: String,
    val detail: String,
    val timestamp: Long
)

private fun buildChatId(first: String, second: String): String =
    listOf(first, second).sorted().joinToString("_")

private fun publicIdentity(user: FirebaseUser): String =
    user.email ?: user.displayName ?: "user-${user.uid.takeLast(6)}"

private fun updateChatPreview(
    db: FirebaseDatabase,
    currentUid: String,
    chat: ChatContact,
    preview: String
) {
    if (chat.isGroup) {
        db.reference.child("group_chats").child(chat.uid).child("participants").get()
            .addOnSuccessListener { participants ->
                participants.children.forEach { participant ->
                    participant.key?.let { uid ->
                        db.reference.child("user_chats").child(uid).child(chat.uid)
                            .child("lastMessage").setValue(preview)
                    }
                }
            }
    } else {
        db.reference.child("user_chats").child(currentUid).child(chat.uid).child("lastMessage").setValue(preview)
        db.reference.child("user_chats").child(chat.uid).child(currentUid).child("lastMessage").setValue(preview)
    }
}

@Composable
private fun OnlineUserBadge(user: UserProfile, onClick: () -> Unit) {
    val avatar = remember(user.photoBase64) {
        user.photoBase64?.takeIf { it.isNotBlank() }?.let { encoded ->
            try {
                val bytes = Base64.decode(encoded, Base64.DEFAULT)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            } catch (_: IllegalArgumentException) {
                null
            }
        }
    }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.width(72.dp).clickable(onClick = onClick).padding(vertical = 6.dp)
    ) {
        Box(
            Modifier.size(58.dp).clip(CircleShape)
                .background(Brush.linearGradient(listOf(Color(0xFF38BDF8), Color(0xFF8B5CF6))))
                .border(1.dp, Color(0x99FFFFFF), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            if (avatar == null) {
                Text(
                    (user.displayName.ifBlank { user.email }).firstOrNull()?.uppercase() ?: "?",
                    color = Color.White,
                    fontWeight = FontWeight.Bold
                )
            } else {
                Image(
                    bitmap = avatar,
                    contentDescription = "${user.displayName.ifBlank { user.email }} profile photo",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            Box(
                Modifier.align(Alignment.BottomEnd).size(16.dp).clip(CircleShape)
                    .background(Color(0xFF0B0D12)).padding(2.dp)
                    .clip(CircleShape).background(Color(0xFF22C55E))
            )
        }
        Text(
            user.displayName.ifBlank { user.email.substringBefore('@') },
            color = Color(0xFFE2E8F0),
            fontSize = 11.sp,
            maxLines = 1
        )
    }
}

class MainActivity : ComponentActivity() {
    private var pendingNotificationChatId by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingNotificationChatId = intent.getStringExtra("chatId")
        val initError: String? = try {
            if (FirebaseApp.getApps(this).isEmpty()) {
                val options = FirebaseOptions.fromResource(this) ?: FirebaseOptions.Builder()
                    .setProjectId("causeire-943c5")
                    .setApplicationId("1:700387414919:android:21f284052de4d27f67b922")
                    .setApiKey("AIzaSyDXm7Uibbkyr9JnNntqJ1NYtOwM7vtAxiI")
                    .setDatabaseUrl(DB_URL)
                    .build()
                FirebaseApp.initializeApp(this, options)
            }
            null
        } catch (t: Throwable) { "${t::class.java.simpleName}: ${t.message}" }
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFF8B5CF6),
                    background = Color(0xFF0B0D12),
                    surface = Color(0xFF151922)
                )
            ) {
                if (initError != null) {
                    Box(Modifier.fillMaxSize().background(Color(0xFF0B0D12)).padding(24.dp), contentAlignment = Alignment.Center) {
                        Text(initError, color = Color(0xFFF87171))
                    }
                } else {
                    val auth = remember { FirebaseAuth.getInstance() }
                    val db = remember { FirebaseDatabase.getInstance(DB_URL) }
                    var currentUser by remember { mutableStateOf(auth.currentUser) }
                    val notificationPermissionLauncher = rememberLauncherForActivityResult(
                        ActivityResultContracts.RequestPermission()
                    ) {}
                    LaunchedEffect(currentUser?.uid) {
                        if (
                            currentUser != null &&
                            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                            ContextCompat.checkSelfPermission(
                                this@MainActivity,
                                Manifest.permission.POST_NOTIFICATIONS
                            ) != PackageManager.PERMISSION_GRANTED
                        ) {
                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }
                    if (currentUser == null) {
                        AuthScreen(auth, db) { currentUser = auth.currentUser }
                    } else {
                        CrusireHomeApp(
                            db,
                            currentUser?.uid ?: "",
                            currentUser?.let(::publicIdentity) ?: "user",
                            pendingNotificationChatId,
                            onNotificationChatOpened = { pendingNotificationChatId = null }
                        ) {
                            val signedOutUid = currentUser?.uid
                            if (signedOutUid == null) {
                                auth.signOut()
                                currentUser = null
                            } else {
                                db.reference.child("users").child(signedOutUid).updateChildren(
                                    mapOf("online" to false, "lastSeen" to ServerValue.TIMESTAMP)
                                ).addOnCompleteListener {
                                    FirebaseMessaging.getInstance().token.addOnCompleteListener { tokenTask ->
                                        if (!tokenTask.isSuccessful) {
                                            auth.signOut()
                                            currentUser = null
                                        } else {
                                            db.reference.child("device_tokens").child(signedOutUid)
                                                .child(tokenTask.result).removeValue()
                                                .addOnCompleteListener {
                                                    auth.signOut()
                                                    currentUser = null
                                                }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingNotificationChatId = intent.getStringExtra("chatId")
    }
}

@Composable
private fun AuthScreen(auth: FirebaseAuth, db: FirebaseDatabase, onAuthSuccess: () -> Unit) {
    val context = LocalContext.current
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var phoneNumber by remember { mutableStateOf("") }
    var verificationCode by remember { mutableStateOf("") }
    var verificationId by remember { mutableStateOf<String?>(null) }
    var statusText by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }

    fun syncUser(uid: String, raw: String) {
        val clean = raw.trim()
        val ref = db.reference.child("users").child(uid)
        ref.child("uid").setValue(uid)
        if (clean.isNotEmpty()) {
            ref.child("email").setValue(clean)
            ref.child("searchEmail").setValue(clean.lowercase())
        }
        ref.child("role").get().addOnSuccessListener { if (!it.exists()) ref.child("role").setValue("user") }
        ref.child("showOnline").get().addOnSuccessListener { if (!it.exists()) ref.child("showOnline").setValue(true) }
    }

    fun finishSignIn(user: FirebaseUser?) {
        if (user == null) {
            isLoading = false
            statusText = "Authentication succeeded without a user account."
            return
        }
        syncUser(user.uid, publicIdentity(user))
        isLoading = false
        onAuthSuccess()
    }

    fun signInWithProvider(providerId: String) {
        val activity = context as? Activity
        if (activity == null) {
            statusText = "Unable to open the sign-in provider."
            return
        }
        isLoading = true
        statusText = ""
        val provider = OAuthProvider.newBuilder(providerId).build()
        auth.startActivityForSignInWithProvider(activity, provider)
            .addOnSuccessListener { result -> finishSignIn(result.user) }
            .addOnFailureListener {
                isLoading = false
                statusText = it.localizedMessage ?: "Sign in with ${providerId.substringBefore('.')} failed."
            }
    }

    fun startPhoneVerification() {
        val phone = phoneNumber.trim()
        val activity = context as? Activity
        if (!phone.startsWith("+") || phone.length < 8) {
            statusText = "Enter a phone number with its country code (for example, +15551234567)."
            return
        }
        if (activity == null) {
            statusText = "Unable to start phone verification."
            return
        }
        isLoading = true
        statusText = ""
        val callbacks = object : PhoneAuthProvider.OnVerificationStateChangedCallbacks() {
            override fun onVerificationCompleted(credential: com.google.firebase.auth.PhoneAuthCredential) {
                auth.signInWithCredential(credential)
                    .addOnSuccessListener { result -> finishSignIn(result.user) }
                    .addOnFailureListener {
                        isLoading = false
                        statusText = it.localizedMessage ?: "Phone sign in failed."
                    }
            }

            override fun onVerificationFailed(error: com.google.firebase.FirebaseException) {
                isLoading = false
                statusText = error.localizedMessage ?: "Phone verification failed."
            }

            override fun onCodeSent(id: String, token: PhoneAuthProvider.ForceResendingToken) {
                verificationId = id
                isLoading = false
                statusText = "Verification code sent."
            }
        }
        val options = PhoneAuthOptions.newBuilder(auth)
            .setPhoneNumber(phone)
            .setTimeout(60L, TimeUnit.SECONDS)
            .setActivity(activity)
            .setCallbacks(callbacks)
            .build()
        PhoneAuthProvider.verifyPhoneNumber(options)
    }

    Column(
        Modifier.fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF101A2D), Color(0xFF090D16), Color(0xFF151126))))
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("CRUSIRE", color = Color(0xFF8B5CF6), fontSize = 32.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text("Sign in or create your account", color = Color(0xFF9CA3AF), fontSize = 14.sp)
        Spacer(Modifier.height(24.dp))
        OutlinedTextField(value = email, onValueChange = { email = it }, label = { Text("Email") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("Password (6+ chars)") },
            singleLine = true,
            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.align(Alignment.Start)) {
            Checkbox(checked = showPassword, onCheckedChange = { showPassword = it })
            Text("Show password", color = Color(0xFFCBD5E1), fontSize = 13.sp)
        }
        Spacer(Modifier.height(20.dp))
        Button(onClick = {
            if (email.isBlank() || password.length < 6) { statusText = "Enter valid email and 6+ char password."; return@Button }
            isLoading = true; statusText = ""
            auth.signInWithEmailAndPassword(email.trim(), password)
                .addOnSuccessListener { finishSignIn(it.user) }
                .addOnFailureListener { isLoading = false; statusText = it.localizedMessage ?: "Sign in failed" }
        }, enabled = !isLoading, modifier = Modifier.fillMaxWidth()) { Text("Sign In") }
        Spacer(Modifier.height(10.dp))
        OutlinedButton(onClick = {
            if (email.isBlank() || password.length < 6) { statusText = "Enter valid email and 6+ char password."; return@OutlinedButton }
            isLoading = true; statusText = ""
            auth.createUserWithEmailAndPassword(email.trim(), password)
                .addOnSuccessListener { finishSignIn(it.user) }
                .addOnFailureListener { isLoading = false; statusText = it.localizedMessage ?: "Sign up failed" }
        }, enabled = !isLoading, modifier = Modifier.fillMaxWidth()) { Text("Create Account") }
        Spacer(Modifier.height(16.dp))
        OutlinedButton(
            onClick = { signInWithProvider("google.com") },
            enabled = !isLoading,
            modifier = Modifier.fillMaxWidth()
        ) { Text("Continue with Google") }
        OutlinedButton(
            onClick = { signInWithProvider("apple.com") },
            enabled = !isLoading,
            modifier = Modifier.fillMaxWidth()
        ) { Text("Continue with Apple") }
        Spacer(Modifier.height(16.dp))
        Text("Sign in with phone", color = Color.White, fontWeight = FontWeight.SemiBold, modifier = Modifier.align(Alignment.Start))
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = phoneNumber,
            onValueChange = { phoneNumber = it },
            label = { Text("Phone number with country code") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        val activeVerificationId = verificationId
        if (activeVerificationId == null) {
            OutlinedButton(
                onClick = { startPhoneVerification() },
                enabled = !isLoading,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
            ) { Text(if (isLoading) "Sending code..." else "Send verification code") }
        } else {
            OutlinedTextField(
                value = verificationCode,
                onValueChange = { verificationCode = it },
                label = { Text("SMS verification code") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
            )
            Button(
                onClick = {
                    if (verificationCode.isBlank()) {
                        statusText = "Enter the verification code."
                        return@Button
                    }
                    isLoading = true
                    val credential = PhoneAuthProvider.getCredential(activeVerificationId, verificationCode.trim())
                    auth.signInWithCredential(credential)
                        .addOnSuccessListener { finishSignIn(it.user) }
                        .addOnFailureListener {
                            isLoading = false
                            statusText = it.localizedMessage ?: "Phone sign in failed."
                        }
                },
                enabled = !isLoading,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
            ) { Text(if (isLoading) "Verifying..." else "Verify and sign in") }
        }
        if (statusText.isNotEmpty()) { Spacer(Modifier.height(14.dp)); Text(statusText, color = Color(0xFFF87171), fontSize = 13.sp) }
    }
}
@Composable
fun CrusireHomeApp(
    db: FirebaseDatabase,
    currentUid: String,
    currentEmail: String,
    notificationChatId: String?,
    onNotificationChatOpened: () -> Unit,
    onSignOut: () -> Unit
) {
    val context = LocalContext.current
    var myRole by remember { mutableStateOf("user") }
    var activeChat by remember { mutableStateOf<ChatContact?>(null) }
    var showAdminScreen by remember { mutableStateOf(false) }
    var showProfileScreen by remember { mutableStateOf(false) }
    var showAddDialog by remember { mutableStateOf(false) }
    var showGroupDialog by remember { mutableStateOf(false) }
    var profileTarget by remember { mutableStateOf<ChatContact?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    val contacts = remember { mutableStateListOf<ChatContact>() }
    val blockedUsers = remember { mutableStateMapOf<String, String>() }
    val onlineUsers = remember { mutableStateListOf<UserProfile>() }
    var readReceiptsEnabled by remember { mutableStateOf(true) }

    LaunchedEffect(currentUid, notificationChatId, contacts.toList()) {
        val target = notificationChatId?.let { id -> contacts.firstOrNull { it.uid == id } }
        if (target != null) {
            activeChat = target
            onNotificationChatOpened()
        }
    }

    LaunchedEffect(currentUid) {
        if (currentUid.isBlank()) return@LaunchedEffect
        val clean = currentEmail.trim()
        val ref = db.reference.child("users").child(currentUid)
        ref.child("uid").setValue(currentUid)
        ref.child("email").setValue(clean)
        ref.child("searchEmail").setValue(clean.lowercase())
        ref.child("showOnline").get().addOnSuccessListener {
            if (!it.exists()) ref.child("showOnline").setValue(true)
        }
    }

    DisposableEffect(currentUid) {
        if (currentUid.isBlank()) return@DisposableEffect onDispose {}
        val blockedRef = db.reference.child("user_private").child(currentUid).child("blocked")
        val blockedListener = object : ValueEventListener {
            override fun onDataChange(s: DataSnapshot) {
                blockedUsers.clear()
                for (entry in s.children) {
                    val uid = entry.key ?: continue
                    blockedUsers[uid] = entry.child("email").getValue(String::class.java) ?: "Unknown"
                }
            }
            override fun onCancelled(e: DatabaseError) {}
        }
        blockedRef.addValueEventListener(blockedListener)
        val settingsRef = db.reference.child("user_private").child(currentUid).child("settings")
        val settingsListener = object : ValueEventListener {
            override fun onDataChange(s: DataSnapshot) {
                if (!s.child("readReceipts").exists()) {
                    settingsRef.child("readReceipts").setValue(true)
                } else {
                    readReceiptsEnabled = s.child("readReceipts").getValue(Boolean::class.java) ?: true
                }
            }
            override fun onCancelled(e: DatabaseError) {
                Toast.makeText(context, e.message, Toast.LENGTH_SHORT).show()
            }
        }
        settingsRef.addValueEventListener(settingsListener)

        val presenceRef = db.reference.child("users").child(currentUid)
        val connectionRef = db.reference.child(".info").child("connected")
        val connectionListener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                if (snapshot.getValue(Boolean::class.java) != true) return
                val offlineState = mapOf<String, Any>(
                    "online" to false,
                    "lastSeen" to ServerValue.TIMESTAMP
                )
                presenceRef.onDisconnect().updateChildren(offlineState).addOnSuccessListener {
                    presenceRef.updateChildren(
                        mapOf("online" to true, "lastSeen" to ServerValue.TIMESTAMP)
                    )
                }.addOnFailureListener {
                    Toast.makeText(context, it.localizedMessage ?: "Unable to update online status.", Toast.LENGTH_SHORT).show()
                }
            }
            override fun onCancelled(e: DatabaseError) {
                Toast.makeText(context, e.message, Toast.LENGTH_SHORT).show()
            }
        }
        connectionRef.addValueEventListener(connectionListener)

        FirebaseMessaging.getInstance().token
            .addOnSuccessListener { token ->
                db.reference.child("device_tokens").child(currentUid).child(token).setValue(true)
            }
            .addOnFailureListener {
                Toast.makeText(context, it.localizedMessage ?: "Unable to register push notifications.", Toast.LENGTH_SHORT).show()
            }

        val roleRef = db.reference.child("users").child(currentUid).child("role")
        val roleListener = object : ValueEventListener {
            override fun onDataChange(s: DataSnapshot) { s.getValue(String::class.java)?.let { if (it.isNotBlank()) myRole = it } }
            override fun onCancelled(e: DatabaseError) {}
        }
        roleRef.addValueEventListener(roleListener)

        val chatsRef = db.reference.child("user_chats").child(currentUid)
        val chatsListener = object : ValueEventListener {
            override fun onDataChange(s: DataSnapshot) {
                val list = mutableListOf<ChatContact>()
                for (c in s.children) {
                    val uid = c.key ?: continue
                    val em = c.child("email").getValue(String::class.java) ?: "Unknown"
                    val last = c.child("lastMessage").getValue(String::class.java) ?: "Tap to chat"
                    val isGroup = c.child("isGroup").getValue(Boolean::class.java) ?: false
                    list.add(ChatContact(uid, em, last, isGroup))
                }
                contacts.clear(); contacts.addAll(list)
            }
            override fun onCancelled(e: DatabaseError) {}
        }
        chatsRef.addValueEventListener(chatsListener)

        val onlineRef = db.reference.child("users").orderByChild("online").equalTo(true).limitToFirst(50)
        val onlineListener = object : ValueEventListener {
            override fun onDataChange(s: DataSnapshot) {
                val list = mutableListOf<UserProfile>()
                for (entry in s.children) {
                    val uid = entry.key ?: continue
                    if (uid == currentUid) continue
                    if (entry.child("showOnline").getValue(Boolean::class.java) == false) continue
                    val userEmail = entry.child("email").getValue(String::class.java) ?: continue
                    list.add(
                        UserProfile(
                            uid,
                            userEmail,
                            entry.child("role").getValue(String::class.java) ?: "user",
                            entry.child("displayName").getValue(String::class.java).orEmpty(),
                            entry.child("photoBase64").getValue(String::class.java)
                        )
                    )
                }
                onlineUsers.clear()
                onlineUsers.addAll(list)
            }
            override fun onCancelled(e: DatabaseError) {
                Toast.makeText(context, e.message, Toast.LENGTH_SHORT).show()
            }
        }
        onlineRef.addValueEventListener(onlineListener)
        onDispose {
            blockedRef.removeEventListener(blockedListener)
            settingsRef.removeEventListener(settingsListener)
            connectionRef.removeEventListener(connectionListener)
            presenceRef.child("online").setValue(false)
            roleRef.removeEventListener(roleListener)
            chatsRef.removeEventListener(chatsListener)
            onlineRef.removeEventListener(onlineListener)
        }
    }

    // Show Admin Screen ONLY if role is "admin"
    if (showAdminScreen && myRole == "admin") {
        BackHandler { showAdminScreen = false }
        AdminScreen(db = db, onBack = { showAdminScreen = false })
        return
    }

    if (showProfileScreen) {
        BackHandler { showProfileScreen = false }
        ProfileScreen(
            db, currentUid, currentEmail, blockedUsers.toMap(), onSignOut,
            onBack = { showProfileScreen = false }
        )
        return
    }

    val viewedProfile = profileTarget
    if (viewedProfile != null) {
        BackHandler { profileTarget = null }
        ProfileScreen(
            db, currentUid, currentEmail, blockedUsers.toMap(), onSignOut,
            viewedUser = viewedProfile,
            onBack = { profileTarget = null }
        )
        return
    }

    val opened = activeChat
    if (opened != null) {
        BackHandler { activeChat = null }
        DirectChatScreen(
            db, currentUid, currentEmail, opened, readReceiptsEnabled,
            onBack = { activeChat = null },
            onViewProfile = { if (!opened.isGroup) profileTarget = opened },
            onBlock = {
                if (!opened.isGroup) {
                    db.reference.child("user_private").child(currentUid).child("blocked")
                        .child(opened.uid).setValue(mapOf("email" to opened.email))
                        .addOnSuccessListener {
                            db.reference.child("user_chats").child(currentUid).child(opened.uid)
                                .removeValue()
                                .addOnSuccessListener { activeChat = null }
                                .addOnFailureListener {
                                    Toast.makeText(context, it.localizedMessage ?: "Unable to remove chat.", Toast.LENGTH_SHORT).show()
                                }
                        }
                        .addOnFailureListener {
                            Toast.makeText(context, it.localizedMessage ?: "Unable to block this user.", Toast.LENGTH_SHORT).show()
                        }
                }
            }
        )
        return
    }

    val unblockedContacts = contacts.filter { it.isGroup || it.uid !in blockedUsers }
    val visibleOnlineUsers = onlineUsers.filter { it.uid !in blockedUsers }
    val filtered = remember(unblockedContacts, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) unblockedContacts
        else unblockedContacts.filter { it.email.lowercase().contains(q) || it.lastMessage.lowercase().contains(q) }
    }

    Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF101A2D), Color(0xFF090D16), Color(0xFF151126))))) {
        Row(Modifier.fillMaxWidth().padding(12.dp).liquidGlass().padding(horizontal = 12.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.weight(1f)) {
                Text("Chats", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text(currentEmail, color = Color(0xFFA8B3C9), fontSize = 11.sp, maxLines = 1)
            }
            if (myRole == "admin") {
                TextButton(
                    onClick = { showAdminScreen = true },
                ) { Text("Admin", fontSize = 11.sp, color = Color(0xFFFCA5A5)) }
            }
            TextButton(onClick = { showProfileScreen = true }) {
                Text("Me", color = Color(0xFFB5C8FF), fontSize = 13.sp)
            }
            TextButton(onClick = { showGroupDialog = true }) {
                Text("Group", color = Color(0xFFC4B5FD), fontSize = 12.sp)
            }
            Button(
                onClick = { showAddDialog = true },
                shape = CircleShape,
                contentPadding = PaddingValues(horizontal = 13.dp, vertical = 8.dp)
            ) { Text("+", fontSize = 18.sp) }
        }

        OutlinedTextField(value = searchQuery, onValueChange = { searchQuery = it }, placeholder = { Text("Search") }, singleLine = true, shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp))

        if (visibleOnlineUsers.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Online now", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                Spacer(Modifier.width(8.dp))
                Text("${visibleOnlineUsers.size}", color = Color(0xFF22C55E), fontSize = 12.sp)
            }
            LazyRow(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(visibleOnlineUsers, key = { it.uid }) { user ->
                    OnlineUserBadge(user) {
                        profileTarget = ChatContact(user.uid, user.email, "Online")
                    }
                }
            }
        }

        if (filtered.isEmpty()) {
            Column(Modifier.weight(1f).fillMaxWidth().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text(if (contacts.isEmpty()) "No people added yet" else "No matching chats", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text("Add someone or start a group conversation.", color = Color(0xFF9CA3AF), fontSize = 13.sp)
                Spacer(Modifier.height(16.dp))
                Button(onClick = { showAddDialog = true }) { Text("+ Add People") }
            }
        } else {
            LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(filtered, key = { it.uid }) { contact ->
                    Card(colors = CardDefaults.cardColors(containerColor = Color.Transparent), shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth().liquidGlass().clickable { activeChat = contact }) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(48.dp).clip(CircleShape).background(Brush.linearGradient(listOf(Color(0xFF38BDF8), Color(0xFF8B5CF6), Color(0xFFEC4899)))), contentAlignment = Alignment.Center) {
                                Text(if (contact.isGroup) "◉" else contact.email.firstOrNull()?.uppercase() ?: "?", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(contact.email, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                                Text(contact.lastMessage, color = Color(0xFF9CA3AF), fontSize = 12.sp, maxLines = 1)
                            }
                            if (!contact.isGroup) {
                                TextButton(onClick = { profileTarget = contact }) {
                                    Text("Profile", color = Color(0xFFA78BFA), fontSize = 11.sp)
                                }
                            }
                            TextButton(onClick = {
                                if (contact.isGroup) {
                                    db.reference.child("group_chats").child(contact.uid)
                                        .child("participants").child(currentUid).removeValue()
                                        .addOnSuccessListener {
                                            db.reference.child("user_chats").child(currentUid).child(contact.uid).removeValue()
                                        }
                                        .addOnFailureListener {
                                            Toast.makeText(context, it.localizedMessage ?: "Unable to leave group.", Toast.LENGTH_SHORT).show()
                                        }
                                } else {
                                    db.reference.child("user_chats").child(currentUid).child(contact.uid).removeValue()
                                        .addOnFailureListener {
                                            Toast.makeText(context, it.localizedMessage ?: "Unable to remove chat.", Toast.LENGTH_SHORT).show()
                                        }
                                }
                            }) { Text("Remove", color = Color(0xFFF87171), fontSize = 11.sp) }
                        }
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        AddPersonDialog(db, currentUid, currentEmail, blockedUsers.keys, { showAddDialog = false }) { contact ->
            showAddDialog = false; activeChat = contact
        }
    }
    if (showGroupDialog) {
        GroupChatDialog(db, currentUid, currentEmail, blockedUsers.keys, onDismiss = { showGroupDialog = false }) { group ->
            showGroupDialog = false
            activeChat = group
        }
    }
}

@Composable
fun AdminScreen(db: FirebaseDatabase, onBack: () -> Unit) {
    val users = remember { mutableStateListOf<UserProfile>() }
    val violations = remember { mutableStateListOf<RuleViolation>() }

    DisposableEffect(Unit) {
        val usersRef = db.reference.child("users").limitToLast(100)
        val usersListener = object : ValueEventListener {
            override fun onDataChange(s: DataSnapshot) {
                val list = mutableListOf<UserProfile>()
                for (c in s.children) {
                    val uid = c.key ?: continue
                    val em = c.child("email").getValue(String::class.java) ?: "Unknown"
                    val rl = c.child("role").getValue(String::class.java) ?: "user"
                    list.add(UserProfile(uid, em, rl))
                }
                users.clear(); users.addAll(list)
            }
            override fun onCancelled(e: DatabaseError) {}
        }
        usersRef.addValueEventListener(usersListener)

        val violRef = db.reference.child("rule_violations").limitToLast(100)
        val violListener = object : ValueEventListener {
            override fun onDataChange(s: DataSnapshot) {
                val list = mutableListOf<RuleViolation>()
                for (c in s.children) {
                    val id = c.key ?: continue
                    val em = c.child("actorEmail").getValue(String::class.java) ?: "Unknown"
                    val rsn = c.child("reason").getValue(String::class.java) ?: "Rule Violation"
                    val dtl = c.child("detail").getValue(String::class.java) ?: ""
                    val ts = c.child("timestamp").getValue(Long::class.java) ?: 0L
                    list.add(RuleViolation(id, em, rsn, dtl, ts))
                }
                violations.clear(); violations.addAll(list.reversed())
            }
            override fun onCancelled(e: DatabaseError) {}
        }
        violRef.addValueEventListener(violListener)
        onDispose { usersRef.removeEventListener(usersListener); violRef.removeEventListener(violListener) }
    }

    Column(Modifier.fillMaxSize().background(Color(0xFF0B0D12))) {
        Row(Modifier.fillMaxWidth().background(Color(0xFF151922)).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("← Back", color = Color(0xFF8B5CF6), fontWeight = FontWeight.Bold) }
            Text("Admin Monitor", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        }
        LazyColumn(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { Text("Rule Violations (${violations.size})", color = Color(0xFFF87171), fontSize = 16.sp, fontWeight = FontWeight.Bold) }
            if (violations.isEmpty()) {
                item { Text("No rule violations detected yet.", color = Color(0xFF9CA3AF), fontSize = 13.sp) }
            } else {
                items(violations, key = { it.id }) { v ->
                    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF151922)), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Text(v.reason, color = Color(0xFFF87171), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Text("User: ${v.actorEmail}", color = Color.White, fontSize = 13.sp)
                            Text("Message: ${v.detail}", color = Color(0xFF9CA3AF), fontSize = 12.sp)
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(10.dp)); Text("All Users (${users.size})", color = Color(0xFFA78BFA), fontSize = 16.sp, fontWeight = FontWeight.Bold) }
            items(users, key = { it.uid }) { u ->
                Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF151922)), modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(u.email, color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Text(u.role, color = Color(0xFFA78BFA), fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
fun AddPersonDialog(
    db: FirebaseDatabase,
    currentUid: String,
    currentEmail: String,
    blockedUids: Set<String>,
    onDismiss: () -> Unit,
    onPersonSelected: (ChatContact) -> Unit
) {
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Type an email to search registered users.") }
    val results = remember { mutableStateListOf<UserProfile>() }

    fun searchUsers(raw: String) {
        val q = raw.trim().lowercase()
        if (q.isEmpty()) { results.clear(); status = "Type an email to search registered users."; return }
        searching = true
        db.reference.child("users").orderByChild("searchEmail").startAt(q).endAt(q + "\uf8ff").limitToFirst(20).get()
            .addOnSuccessListener { snap ->
                searching = false; results.clear()
                for (c in snap.children) {
                    val uid = c.key ?: continue
                    if (uid == currentUid || uid in blockedUids) continue
                    val em = c.child("email").getValue(String::class.java) ?: continue
                    val rl = c.child("role").getValue(String::class.java) ?: "user"
                    results.add(UserProfile(uid, em, rl))
                }
                status = if (results.isEmpty()) "No user found for \"$q\"." else ""
            }
            .addOnFailureListener { searching = false; status = it.localizedMessage ?: "Search failed" }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF151922),
        title = { Text("Add People to Chat", color = Color.White, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                OutlinedTextField(value = query, onValueChange = { query = it; searchUsers(it) }, placeholder = { Text("Search by email...") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(10.dp))
                if (searching) Text("Searching...", color = Color(0xFFA78BFA), fontSize = 13.sp)
                else if (status.isNotEmpty()) Text(status, color = Color(0xFF9CA3AF), fontSize = 13.sp)
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 220.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(results, key = { it.uid }) { user ->
                        Row(Modifier.fillMaxWidth().background(Color(0xFF0B0D12), RoundedCornerShape(10.dp)).padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(Modifier.weight(1f)) {
                                Text(user.email, color = Color.White, fontSize = 13.sp)
                                Text(user.role, color = Color(0xFFA78BFA), fontSize = 11.sp)
                            }
                            Button(onClick = {
                                db.reference.child("user_chats").child(currentUid).child(user.uid).setValue(mapOf("email" to user.email, "lastMessage" to "Connected on CRUSIRE"))
                                db.reference.child("user_chats").child(user.uid).child(currentUid).setValue(mapOf("email" to currentEmail, "lastMessage" to "Connected on CRUSIRE"))
                                onPersonSelected(ChatContact(user.uid, user.email, "Connected on CRUSIRE"))
                            }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) { Text("Chat", fontSize = 12.sp) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close", color = Color(0xFFA78BFA)) } }
    )
}

@Composable
private fun GroupChatDialog(
    db: FirebaseDatabase,
    currentUid: String,
    currentEmail: String,
    blockedUids: Set<String>,
    onDismiss: () -> Unit,
    onCreated: (ChatContact) -> Unit
) {
    var title by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf("") }
    val users = remember { mutableStateListOf<UserProfile>() }
    val selected = remember { mutableStateMapOf<String, UserProfile>() }

    fun searchUsers(raw: String) {
        val q = raw.trim().lowercase()
        if (q.isEmpty()) {
            users.clear()
            return
        }
        searching = true
        db.reference.child("users").orderByChild("searchEmail")
            .startAt(q).endAt(q + "\uf8ff").limitToFirst(20).get()
            .addOnSuccessListener { snapshot ->
                users.clear()
                for (entry in snapshot.children) {
                    val uid = entry.key ?: continue
                    if (uid == currentUid || uid in blockedUids) continue
                    val email = entry.child("email").getValue(String::class.java) ?: continue
                    users.add(UserProfile(uid, email, "user"))
                }
                searching = false
            }
            .addOnFailureListener {
                searching = false
                feedback = it.localizedMessage ?: "Unable to search users."
            }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF151922),
        title = { Text("Create group", color = Color.White, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Group name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it; searchUsers(it) },
                    placeholder = { Text("Find people by email") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    if (searching) "Searching…" else "${selected.size} people selected",
                    color = Color(0xFFA78BFA),
                    fontSize = 12.sp,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
                if (feedback.isNotEmpty()) Text(feedback, color = Color(0xFFF87171), fontSize = 12.sp)
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 180.dp)) {
                    items(users, key = { it.uid }) { user ->
                        val isSelected = user.uid in selected
                        TextButton(
                            onClick = {
                                if (isSelected) selected.remove(user.uid) else selected[user.uid] = user
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                "${if (isSelected) "✓ " else "+ "}${user.email}",
                                color = if (isSelected) Color(0xFFA78BFA) else Color.White
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val cleanTitle = title.trim()
                if (cleanTitle.isEmpty() || selected.isEmpty()) {
                    feedback = "Add a group name and at least one person."
                    return@TextButton
                }
                val groupRef = db.reference.child("group_chats").push()
                val groupId = groupRef.key
                if (groupId == null) {
                    feedback = "Unable to create the group."
                    return@TextButton
                }
                val participants = selected.keys + currentUid
                val emails = selected.mapValues { it.value.email } + (currentUid to currentEmail)
                val updates = mutableMapOf<String, Any>()
                updates["group_chats/$groupId"] = mapOf(
                        "title" to cleanTitle,
                        "createdBy" to currentUid,
                        "participants" to participants.associateWith { true },
                        "participantEmails" to emails,
                        "createdAt" to System.currentTimeMillis()
                    )
                participants.forEach { participantUid ->
                    updates["user_chats/$participantUid/$groupId"] =
                        mapOf("email" to cleanTitle, "lastMessage" to "Group created", "isGroup" to true)
                }
                db.reference.updateChildren(updates).addOnSuccessListener {
                    onCreated(ChatContact(groupId, cleanTitle, "Group created", true))
                }.addOnFailureListener {
                    feedback = it.localizedMessage ?: "Unable to create the group."
                }
            }) { Text("Create", color = Color(0xFFA78BFA)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = Color(0xFF9CA3AF)) } }
    )
}

@Composable
fun DirectChatScreen(
    db: FirebaseDatabase,
    currentUid: String,
    currentEmail: String,
    otherUser: ChatContact,
    readReceiptsEnabled: Boolean,
    onBack: () -> Unit,
    onViewProfile: () -> Unit,
    onBlock: () -> Unit
) {
    val chatId = remember(currentUid, otherUser.uid, otherUser.isGroup) {
        if (otherUser.isGroup) otherUser.uid else buildChatId(currentUid, otherUser.uid)
    }
    var draft by remember { mutableStateOf("") }
    var showSearch by remember { mutableStateOf(false) }
    var msgQuery by remember { mutableStateOf("") }
    var showActions by remember { mutableStateOf(false) }
    val messages = remember { mutableStateListOf<DirectMessage>() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var sendingPhoto by remember { mutableStateOf(false) }
    var photoFeedback by remember { mutableStateOf("") }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            sendingPhoto = true
            scope.launch {
                try {
                    val photo = withContext(Dispatchers.IO) {
                        encodeProfilePhoto(context.contentResolver, uri)
                    }
                    db.reference.child("direct_messages").child(chatId).push().setValue(
                        mapOf(
                            "senderUid" to currentUid,
                            "senderEmail" to currentEmail,
                            "text" to "",
                            "photoBase64" to photo,
                            "recipientUids" to if (otherUser.isGroup) emptyMap<String, Boolean>() else mapOf(otherUser.uid to true),
                            "timestamp" to System.currentTimeMillis()
                        )
                    ).addOnSuccessListener {
                        updateChatPreview(db, currentUid, otherUser, "📷 Photo")
                    }.addOnFailureListener { photoFeedback = it.localizedMessage ?: "Unable to share photo." }
                } catch (error: IOException) {
                    photoFeedback = error.localizedMessage ?: "Unable to read the selected photo."
                } catch (error: SecurityException) {
                    photoFeedback = error.localizedMessage ?: "Unable to read the selected photo."
                } finally {
                    sendingPhoto = false
                }
            }
        }
    }

    DisposableEffect(chatId) {
        val messagesRef = db.reference.child("direct_messages").child(chatId)
        val query = messagesRef.limitToLast(100)
        val listener = object : ValueEventListener {
            override fun onDataChange(s: DataSnapshot) {
                val list = mutableListOf<DirectMessage>()
                for (c in s.children) {
                    val id = c.key ?: continue
                    val sUid = c.child("senderUid").getValue(String::class.java) ?: ""
                    val sEm = c.child("senderEmail").getValue(String::class.java) ?: ""
                    val tx = c.child("text").getValue(String::class.java) ?: ""
                    val ts = c.child("timestamp").getValue(Long::class.java) ?: 0L
                    val photo = c.child("photoBase64").getValue(String::class.java)
                    val readBy = c.child("readBy").children.mapNotNull { it.key }.toSet()
                    if (tx.isNotBlank() || !photo.isNullOrBlank()) {
                        list.add(DirectMessage(id, sUid, sEm, tx, ts, photo, readBy))
                        if (
                            readReceiptsEnabled &&
                            sUid != currentUid &&
                            !c.child("readBy").hasChild(currentUid)
                        ) {
                            messagesRef.child(id).child("readBy").child(currentUid).setValue(ServerValue.TIMESTAMP)
                        }
                    }
                }
                messages.clear(); messages.addAll(list)
            }
            override fun onCancelled(e: DatabaseError) {}
        }
        query.addValueEventListener(listener)
        onDispose { query.removeEventListener(listener) }
    }

    val visible = remember(messages.toList(), msgQuery, showSearch) {
        val q = if (showSearch) msgQuery.trim().lowercase() else ""
        if (q.isEmpty()) messages.toList() else messages.filter { it.text.lowercase().contains(q) }
    }

    Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF101A2D), Color(0xFF090D16), Color(0xFF151126))))) {
        Row(Modifier.fillMaxWidth().padding(10.dp).liquidGlass().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                TextButton(onClick = onBack) { Text("<- Back", color = Color(0xFF8B5CF6), fontWeight = FontWeight.Bold) }
                Text(
                    otherUser.email,
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    modifier = Modifier.clickable { if (!otherUser.isGroup) onViewProfile() }
                )
            }
            Box {
                TextButton(onClick = { showActions = true }) { Text("⋮", color = Color(0xFFA78BFA), fontSize = 20.sp) }
                DropdownMenu(expanded = showActions, onDismissRequest = { showActions = false }) {
                    if (!otherUser.isGroup) {
                        DropdownMenuItem(text = { Text("View profile") }, onClick = {
                            showActions = false
                            onViewProfile()
                        })
                        DropdownMenuItem(text = { Text("Block user") }, onClick = {
                            showActions = false
                            onBlock()
                        })
                    }
                }
            }
            TextButton(onClick = { showSearch = !showSearch; if (!showSearch) msgQuery = "" }) {
                Text(if (showSearch) "Done" else "Search", color = Color(0xFFA78BFA), fontSize = 13.sp)
            }
        }
        if (showSearch) {
            OutlinedTextField(value = msgQuery, onValueChange = { msgQuery = it }, placeholder = { Text("Search in chat") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp))
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(visible, key = { it.id }) { msg ->
                val mine = msg.senderUid == currentUid
                Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
                    val bubbleShape = RoundedCornerShape(16.dp)
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Color.Transparent),
                        shape = bubbleShape,
                        modifier = if (mine) {
                            Modifier.clip(bubbleShape)
                                .background(Brush.linearGradient(listOf(Color(0xFF4F8DF7), Color(0xFF7655D9))))
                                .border(1.dp, Color(0x77FFFFFF), bubbleShape)
                        } else {
                            Modifier.liquidGlass(bubbleShape)
                        }
                    ) {
                        Column(Modifier.padding(8.dp)) {
                            if (!mine && otherUser.isGroup) {
                                Text(msg.senderEmail, color = Color(0xFFE9D5FF), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                            msg.photoBase64?.let { encoded ->
                                val image = remember(encoded) {
                                    try {
                                        val bytes = Base64.decode(encoded, Base64.DEFAULT)
                                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                                    } catch (_: IllegalArgumentException) {
                                        null
                                    }
                                }
                                if (image != null) {
                                    Image(
                                        bitmap = image,
                                        contentDescription = "Shared photo",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.sizeIn(maxWidth = 240.dp, maxHeight = 240.dp).clip(RoundedCornerShape(10.dp))
                                    )
                                }
                            }
                            if (msg.text.isNotBlank()) Text(msg.text, color = Color.White, fontSize = 15.sp)
                            if (mine && readReceiptsEnabled) {
                                val seen = if (otherUser.isGroup) {
                                    msg.readBy.any { it != currentUid }
                                } else {
                                    otherUser.uid in msg.readBy
                                }
                                Text(
                                    if (seen) "✓✓ Seen" else "✓✓",
                                    color = if (seen) Color(0xFF67E8F9) else Color(0xFFDCE6FF),
                                    fontSize = 10.sp,
                                    modifier = Modifier.align(Alignment.End)
                                )
                            }
                        }
                    }
                }
            }
        }
        if (photoFeedback.isNotEmpty()) Text(photoFeedback, color = Color(0xFFF87171), fontSize = 12.sp, modifier = Modifier.padding(horizontal = 12.dp))
        if (sendingPhoto) Text("Preparing photo…", color = Color(0xFFA78BFA), fontSize = 12.sp, modifier = Modifier.padding(horizontal = 12.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlass(RoundedCornerShape(26.dp))
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(
                onClick = {
                    photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
                enabled = !sendingPhoto
            ) { Text("＋", color = Color(0xFFA78BFA), fontSize = 20.sp) }
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                placeholder = { Text("Message") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            Button(onClick = {
                val clean = draft.trim()
                if (clean.isNotEmpty() && currentUid.isNotBlank() && otherUser.uid.isNotBlank()) {
                    val matchedWord = BANNED_WORDS.firstOrNull { clean.lowercase().contains(it) }
                    if (matchedWord != null) {
                        db.reference.child("rule_violations").push().setValue(
                            mapOf(
                                "actorEmail" to currentEmail,
                                "reason" to "Used banned word: $matchedWord",
                                "detail" to clean,
                                "timestamp" to System.currentTimeMillis()
                            )
                        )
                    }
                    db.reference.child("direct_messages").child(chatId).push().setValue(
                        mapOf(
                            "senderUid" to currentUid,
                            "senderEmail" to currentEmail,
                            "text" to clean,
                            "recipientUids" to if (otherUser.isGroup) emptyMap<String, Boolean>() else mapOf(otherUser.uid to true),
                            "timestamp" to System.currentTimeMillis()
                        )
                    )
                    updateChatPreview(db, currentUid, otherUser, clean)
                    draft = ""
                }
            }) {
                Text("Send")
            }
        }
    }
}

@Composable
private fun ProfileScreen(
    db: FirebaseDatabase,
    currentUid: String,
    currentEmail: String,
    blockedUsers: Map<String, String>,
    onSignOut: () -> Unit,
    viewedUser: ChatContact? = null,
    onBack: () -> Unit
) {
    val isOwner = viewedUser == null
    val profileUid = viewedUser?.uid ?: currentUid
    var displayName by remember(profileUid) {
        mutableStateOf((viewedUser?.email ?: currentEmail).substringBefore('@').ifBlank { "user" })
    }
    var about by remember(profileUid) { mutableStateOf("") }
    var photoBase64 by remember(profileUid) { mutableStateOf<String?>(null) }
    var showOnline by remember(profileUid) { mutableStateOf(true) }
    var readReceipts by remember(currentUid) { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var processingPhoto by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf("") }
    var feedbackIsError by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val userRef = remember(db, profileUid) { db.reference.child("users").child(profileUid) }
    val settingsRef = remember(db, currentUid) {
        db.reference.child("user_private").child(currentUid).child("settings")
    }

    DisposableEffect(userRef, settingsRef, isOwner) {
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                snapshot.child("displayName").getValue(String::class.java)
                    ?.takeIf { it.isNotBlank() }
                    ?.let { displayName = it }
                about = snapshot.child("about").getValue(String::class.java) ?: ""
                photoBase64 = snapshot.child("photoBase64").getValue(String::class.java)
                showOnline = snapshot.child("showOnline").getValue(Boolean::class.java) ?: true
            }

            override fun onCancelled(error: DatabaseError) {
                feedback = error.message
                feedbackIsError = true
            }
        }
        userRef.addValueEventListener(listener)
        val settingsListener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                if (!snapshot.child("readReceipts").exists()) {
                    settingsRef.child("readReceipts").setValue(true)
                } else {
                    readReceipts = snapshot.child("readReceipts").getValue(Boolean::class.java) ?: true
                }
            }
            override fun onCancelled(error: DatabaseError) {
                feedback = error.message
                feedbackIsError = true
            }
        }
        if (isOwner) settingsRef.addValueEventListener(settingsListener)
        onDispose {
            userRef.removeEventListener(listener)
            if (isOwner) settingsRef.removeEventListener(settingsListener)
        }
    }

    val avatar = remember(photoBase64) {
        photoBase64?.takeIf { it.isNotBlank() }?.let { encoded ->
            try {
                val bytes = Base64.decode(encoded, Base64.DEFAULT)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            } catch (_: IllegalArgumentException) {
                null
            }
        }
    }
    val photoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            processingPhoto = true
            feedback = ""
            scope.launch {
                try {
                    photoBase64 = withContext(Dispatchers.IO) {
                        encodeProfilePhoto(context.contentResolver, uri)
                    }
                    feedback = "Photo selected. Save to apply it."
                    feedbackIsError = false
                } catch (error: IOException) {
                    feedback = error.localizedMessage ?: "Unable to read the selected photo."
                    feedbackIsError = true
                } catch (error: SecurityException) {
                    feedback = error.localizedMessage ?: "Permission to read the selected photo was denied."
                    feedbackIsError = true
                } finally {
                    processingPhoto = false
                }
            }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF101A2D), Color(0xFF090D16), Color(0xFF151126))))
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(Modifier.fillMaxWidth().liquidGlass().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) {
                Text("<- Back", color = Color(0xFFA78BFA), fontWeight = FontWeight.Bold)
            }
            Text(if (isOwner) "My profile" else "Profile", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(24.dp))
        Box(
            Modifier
                .size(112.dp)
                .clip(CircleShape)
                .background(Color(0xFF8B5CF6))
                .border(2.dp, Color(0xFFA78BFA), CircleShape)
                .then(if (isOwner) Modifier.clickable {
                    photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                } else Modifier),
            contentAlignment = Alignment.Center
        ) {
            if (avatar == null) {
                Text(
                    displayName.firstOrNull()?.uppercase() ?: "?",
                    color = Color.White,
                    fontSize = 36.sp,
                    fontWeight = FontWeight.Bold
                )
            } else {
                Image(
                    bitmap = avatar,
                    contentDescription = "Profile photo",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            if (isOwner) {
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF151922))
                        .border(2.dp, Color(0xFF0B0D12), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text("Edit", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(displayName, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text(
            if (!isOwner) viewedUser?.email.orEmpty()
            else if (processingPhoto) "Loading photo..." else "Tap the avatar to change your photo",
            color = Color(0xFF9CA3AF),
            fontSize = 13.sp
        )
        if (isOwner) Spacer(Modifier.height(24.dp))
        if (isOwner) {
        OutlinedTextField(
            value = displayName,
            onValueChange = {
                displayName = it
                feedback = ""
            },
            label = { Text("Display name") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = about,
            onValueChange = { about = it; feedback = "" },
            label = { Text("About") },
            minLines = 2,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(16.dp))
        Button(
            onClick = {
                val trimmedName = displayName.trim()
                if (trimmedName.isEmpty()) {
                    feedback = "Display name cannot be empty."
                    feedbackIsError = true
                    return@Button
                }
                if (currentUid.isBlank()) {
                    feedback = "Unable to save profile without a signed-in user."
                    feedbackIsError = true
                    return@Button
                }
                saving = true
                feedback = ""
                userRef.updateChildren(
                    mapOf("displayName" to trimmedName, "about" to about.trim(), "photoBase64" to photoBase64)
                ).addOnSuccessListener {
                    displayName = trimmedName
                    feedback = "Profile saved."
                    feedbackIsError = false
                    saving = false
                }.addOnFailureListener { error ->
                    feedback = error.localizedMessage ?: "Unable to save profile."
                    feedbackIsError = true
                    saving = false
                }
            },
            enabled = !saving && !processingPhoto,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (saving) "Saving..." else "Save")
        }
        Spacer(Modifier.height(18.dp))
        Text("Privacy & messages", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.Start))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Show when I'm online", color = Color.White, fontSize = 14.sp)
                Text("Let other people see your online status.", color = Color(0xFF9CA3AF), fontSize = 11.sp)
            }
            Switch(
                checked = showOnline,
                onCheckedChange = { enabled ->
                    val previous = showOnline
                    showOnline = enabled
                    userRef.child("showOnline").setValue(enabled).addOnFailureListener { error ->
                        showOnline = previous
                        feedback = error.localizedMessage ?: "Unable to update online visibility."
                        feedbackIsError = true
                    }
                }
            )
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Read receipts", color = Color.White, fontSize = 14.sp)
                Text("Show a seen status when you read messages.", color = Color(0xFF9CA3AF), fontSize = 11.sp)
            }
            Switch(
                checked = readReceipts,
                onCheckedChange = { enabled ->
                    val previous = readReceipts
                    readReceipts = enabled
                    settingsRef.child("readReceipts").setValue(enabled).addOnFailureListener { error ->
                        readReceipts = previous
                        feedback = error.localizedMessage ?: "Unable to update read receipt settings."
                        feedbackIsError = true
                    }
                }
            )
        }
        Spacer(Modifier.height(12.dp))
        Text("Blocked people", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.Start))
        if (blockedUsers.isEmpty()) {
            Text("No blocked people", color = Color(0xFF9CA3AF), fontSize = 13.sp, modifier = Modifier.align(Alignment.Start).padding(top = 8.dp))
        } else {
            blockedUsers.forEach { (uid, email) ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(email, color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    TextButton(onClick = {
                        db.reference.child("user_private").child(currentUid).child("blocked").child(uid).removeValue()
                            .addOnSuccessListener {
                                feedback = "User unblocked."
                                feedbackIsError = false
                            }
                            .addOnFailureListener { error ->
                                feedback = error.localizedMessage ?: "Unable to unblock user."
                                feedbackIsError = true
                            }
                    }) { Text("Unblock", color = Color(0xFFA78BFA)) }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        TextButton(onClick = onSignOut, modifier = Modifier.align(Alignment.Start)) {
            Text("Log out", color = Color(0xFFF87171))
        }
        } else {
            if (about.isNotBlank()) {
                Spacer(Modifier.height(20.dp))
                Text("About", color = Color(0xFFA78BFA), fontSize = 13.sp, modifier = Modifier.align(Alignment.Start))
                Text(about, color = Color.White, fontSize = 15.sp, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
            }
        }
        if (feedback.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Text(
                feedback,
                color = if (feedbackIsError) Color(0xFFF87171) else Color(0xFFA78BFA),
                fontSize = 13.sp
            )
        }
        }
    }
}

private fun encodeProfilePhoto(contentResolver: ContentResolver, uri: Uri): String {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    val boundsStream = contentResolver.openInputStream(uri)
        ?: throw IOException("Unable to open the selected photo.")
    boundsStream.use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
        throw IOException("The selected file is not a supported image.")
    }

    var sampleSize = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sampleSize > 1024) {
        sampleSize *= 2
    }
    val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
    val imageStream = contentResolver.openInputStream(uri)
        ?: throw IOException("Unable to reopen the selected photo.")
    val bitmap = imageStream.use { BitmapFactory.decodeStream(it, null, options) }
        ?: throw IOException("Unable to decode the selected photo.")
    val scale = minOf(1f, 512f / maxOf(bitmap.width, bitmap.height))
    val profileBitmap = if (scale < 1f) {
        Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * scale).toInt().coerceAtLeast(1),
            (bitmap.height * scale).toInt().coerceAtLeast(1),
            true
        ).also { bitmap.recycle() }
    } else {
        bitmap
    }

    return try {
        ByteArrayOutputStream().use { output ->
            if (!profileBitmap.compress(Bitmap.CompressFormat.JPEG, 82, output)) {
                throw IOException("Unable to encode the selected photo.")
            }
            Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP)
        }
    } finally {
        profileBitmap.recycle()
    }
}
