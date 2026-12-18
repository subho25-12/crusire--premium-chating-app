package com.crusire.app

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ValueEventListener
import com.google.firebase.storage.FirebaseStorage
import java.net.HttpURLConnection
import java.net.URL
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val DB_URL = "https://causeire-943c5-default-rtdb.asia-southeast1.firebasedatabase.app"
private val BANNED_WORDS = setOf("abuse", "harassment", "threat")

data class ChatContact(val uid: String, val email: String, val lastMessage: String)
private data class DirectMessage(
    val id: String,
    val senderUid: String,
    val senderEmail: String,
    val text: String,
    val timestamp: Long,
    val mediaType: String = "",
    val mediaData: String = "",
    val readBy: Map<String, Boolean> = emptyMap(),
    val edited: Boolean = false,
    val mediaUrl: String = ""
)
private data class Story(
    val id: String,
    val ownerUid: String,
    val ownerName: String,
    val mediaType: String,
    val mediaData: String,
    val createdAt: Long,
    val expiresAt: Long,
    val mediaUrl: String = ""
)
private data class UserProfile(val uid: String, val email: String, val role: String)
private data class RuleViolation(
    val id: String,
    val actorEmail: String,
    val reason: String,
    val detail: String,
    val timestamp: Long
)

private fun DataSnapshot.stringValue(): String? = value as? String
private fun DataSnapshot.booleanValue(): Boolean? = value as? Boolean
private fun DataSnapshot.longValue(): Long? = (value as? Number)?.toLong()

private const val STORY_LIFETIME_MS = 12 * 60 * 60 * 1000L
private const val MAX_MEDIA_BYTES = 5 * 1024 * 1024
private const val CHAT_PAGE_SIZE = 5

private fun parseMessages(snapshot: DataSnapshot, currentUid: String, readReceiptsEnabled: Boolean): List<DirectMessage> {
    val parsed = mutableListOf<DirectMessage>()
    for (child in snapshot.children) {
        val id = child.key ?: continue
        val senderUid = child.child("senderUid").stringValue() ?: ""
        val text = child.child("text").stringValue() ?: ""
        val mediaType = child.child("mediaType").stringValue() ?: ""
        val mediaData = child.child("mediaData").stringValue() ?: ""
        val mediaUrl = child.child("mediaUrl").stringValue() ?: ""
        val readBy = child.child("readBy").children.associate {
            it.key.orEmpty() to (it.booleanValue() ?: false)
        }
        if (senderUid != currentUid && readReceiptsEnabled && readBy[currentUid] != true) {
            child.ref.child("readBy").child(currentUid).setValue(true)
        }
        if (text.isNotBlank() || mediaData.isNotBlank() || mediaUrl.isNotBlank()) {
            parsed.add(
                DirectMessage(
                    id = id,
                    senderUid = senderUid,
                    senderEmail = child.child("senderEmail").stringValue() ?: "",
                    text = text,
                    timestamp = child.child("timestamp").longValue() ?: 0L,
                    mediaType = mediaType,
                    mediaData = mediaData,
                    readBy = readBy,
                    edited = child.child("edited").booleanValue() ?: false,
                    mediaUrl = mediaUrl
                )
            )
        }
    }
    return parsed
}

private fun uploadMedia(
    uri: Uri,
    objectPath: String,
    onSuccess: (String) -> Unit,
    onFailure: (String) -> Unit
) {
    try {
        val storageRef = FirebaseStorage.getInstance().reference.child(objectPath)
        storageRef.putFile(uri)
            .continueWithTask { task ->
                if (!task.isSuccessful) {
                    throw task.exception ?: IOException("Unable to upload media.")
                }
                storageRef.downloadUrl
            }
            .addOnSuccessListener { onSuccess(it.toString()) }
            .addOnFailureListener { onFailure(it.localizedMessage ?: "Unable to upload media.") }
    } catch (error: Exception) {
        onFailure(error.localizedMessage ?: "Firebase Storage is unavailable.")
    }
}

private fun buildChatId(first: String, second: String): String =
    listOf(first, second).sorted().joinToString("_")

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val initError: String? = try {
            if (FirebaseApp.getApps(this).isEmpty()) {
                val options = FirebaseOptions.fromResource(this) ?: FirebaseOptions.Builder()
                    .setProjectId("causeire-943c5")
                    .setApplicationId("1:700387414919:android:21f284052de4d27f67b922")
                    .setApiKey("AIzaSyDXm7Uibbkyr9JnNntqJ1NYtOwM7vtAxiI")
                    .setDatabaseUrl(DB_URL)
                    .setStorageBucket("causeire-943c5.firebasestorage.app")
                    .build()
                FirebaseApp.initializeApp(this, options)
            }
            null
        } catch (t: Throwable) { "${t::class.java.simpleName}: ${t.message}" }
        setContent {
            val preferences = remember {
                getSharedPreferences("crusire_preferences", MODE_PRIVATE)
            }
            var isDarkMode by remember {
                mutableStateOf(preferences.getBoolean("dark_mode", true))
            }
            MaterialTheme(
                colorScheme = if (isDarkMode) {
                    darkColorScheme(
                        primary = Color(0xFF8B5CF6),
                        background = Color(0xFF0B0D12),
                        surface = Color(0xFF151922)
                    )
                } else {
                    lightColorScheme(
                        primary = Color(0xFF6D28D9),
                        background = Color(0xFFF7F8FC),
                        surface = Color.White
                    )
                }
            ) {
                if (initError != null) {
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(24.dp), contentAlignment = Alignment.Center) {
                        Text(initError, color = Color(0xFFF87171))
                    }
                } else {
                    val auth = remember { FirebaseAuth.getInstance() }
                    val db = remember { FirebaseDatabase.getInstance(DB_URL) }
                    var currentUser by remember { mutableStateOf(auth.currentUser) }
                    if (currentUser == null) {
                        AuthScreen(auth, db) { currentUser = auth.currentUser }
                    } else {
                        CrusireHomeApp(
                            db,
                            currentUser?.uid ?: "",
                            currentUser?.email ?: "user",
                            isDarkMode = isDarkMode,
                            onDarkModeChange = { enabled ->
                                isDarkMode = enabled
                                preferences.edit().putBoolean("dark_mode", enabled).apply()
                            }
                        ) {
                            auth.signOut()
                            currentUser = null
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AuthScreen(auth: FirebaseAuth, db: FirebaseDatabase, onAuthSuccess: () -> Unit) {
    var username by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }
    fun syncUser(uid: String, raw: String, rawUsername: String) {
        val clean = raw.trim()
        val cleanUsername = rawUsername.trim()
        val ref = db.reference.child("users").child(uid)
        ref.child("uid").setValue(uid)
        ref.child("email").setValue(clean)
        ref.child("searchEmail").setValue(clean.lowercase())
        if (cleanUsername.isNotBlank()) {
            ref.child("username").setValue(cleanUsername)
            ref.child("displayName").setValue(cleanUsername)
        }
        ref.child("role").get().addOnSuccessListener { if (!it.exists()) ref.child("role").setValue("user") }
    }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("CRUSIRE", color = Color(0xFF8B5CF6), fontSize = 32.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text("Sign in or create your account", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
        Spacer(Modifier.height(24.dp))
        OutlinedTextField(
            value = username,
            onValueChange = { username = it },
            label = { Text("Username (for new accounts)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(value = email, onValueChange = { email = it }, label = { Text("Email") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("Password (6+ chars)") },
            singleLine = true,
            visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                TextButton(onClick = { passwordVisible = !passwordVisible }) {
                    Text(if (passwordVisible) "Hide" else "Show", color = Color(0xFFA78BFA))
                }
            },
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(20.dp))
        Button(onClick = {
            if (email.isBlank() || password.length < 6) { statusText = "Enter valid email and 6+ char password."; return@Button }
            isLoading = true; statusText = ""
            auth.signInWithEmailAndPassword(email.trim(), password)
                .addOnSuccessListener { res -> res.user?.uid?.let { syncUser(it, email, username) }; isLoading = false; onAuthSuccess() }
                .addOnFailureListener { isLoading = false; statusText = it.localizedMessage ?: "Sign in failed" }
        }, enabled = !isLoading, modifier = Modifier.fillMaxWidth()) { Text("Sign In") }
        Spacer(Modifier.height(10.dp))
        OutlinedButton(onClick = {
            if (email.isBlank() || password.length < 6) { statusText = "Enter valid email and 6+ char password."; return@OutlinedButton }
            if (username.isBlank()) { statusText = "Choose a username for your new account."; return@OutlinedButton }
            isLoading = true; statusText = ""
            auth.createUserWithEmailAndPassword(email.trim(), password)
                .addOnSuccessListener { res -> res.user?.uid?.let { syncUser(it, email, username) }; isLoading = false; onAuthSuccess() }
                .addOnFailureListener { isLoading = false; statusText = it.localizedMessage ?: "Sign up failed" }
        }, enabled = !isLoading, modifier = Modifier.fillMaxWidth()) { Text("Create Account") }
        if (statusText.isNotEmpty()) { Spacer(Modifier.height(14.dp)); Text(statusText, color = Color(0xFFF87171), fontSize = 13.sp) }
    }
}

@Composable
private fun SettingsScreen(
    db: FirebaseDatabase,
    currentUid: String,
    isDarkMode: Boolean,
    onDarkModeChange: (Boolean) -> Unit,
    onBack: () -> Unit
) {
    val settingsRef = remember(db, currentUid) {
        db.reference.child("users").child(currentUid).child("settings")
    }
    var photosEnabled by remember { mutableStateOf(true) }
    var videosEnabled by remember { mutableStateOf(true) }
    var readReceiptsEnabled by remember { mutableStateOf(true) }
    var onlineStatusEnabled by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }

    DisposableEffect(settingsRef) {
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                photosEnabled = snapshot.child("photoSharing").booleanValue() ?: true
                videosEnabled = snapshot.child("videoSharing").booleanValue() ?: true
                readReceiptsEnabled = snapshot.child("readReceipts").booleanValue() ?: true
                onlineStatusEnabled = snapshot.child("onlineStatus").booleanValue() ?: true
            }
            override fun onCancelled(databaseError: DatabaseError) { error = databaseError.message }
        }
        settingsRef.addValueEventListener(listener)
        onDispose { settingsRef.removeEventListener(listener) }
    }

    fun saveSetting(key: String, value: Boolean) {
        settingsRef.child(key).setValue(value)
            .addOnFailureListener { error = it.localizedMessage ?: "Unable to save setting." }
    }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState()).padding(20.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("← Back", color = Color(0xFFA78BFA), fontWeight = FontWeight.Bold) }
            Text("Settings", color = MaterialTheme.colorScheme.onBackground, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(18.dp))
        Text("Privacy & sharing", color = Color(0xFFA78BFA), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        SettingRow("Photo sharing", "Allow sending and receiving photos in chats", photosEnabled) {
            photosEnabled = it
            saveSetting("photoSharing", it)
        }
        SettingRow("Video sharing", "Allow sending and receiving videos in chats", videosEnabled) {
            videosEnabled = it
            saveSetting("videoSharing", it)
        }
        SettingRow("Read receipts", "Let people know when you have read their messages", readReceiptsEnabled) {
            readReceiptsEnabled = it
            saveSetting("readReceipts", it)
        }
        SettingRow("Online status", "Show when you are active", onlineStatusEnabled) {
            onlineStatusEnabled = it
            saveSetting("onlineStatus", it)
        }
        Spacer(Modifier.height(12.dp))
        Text("Appearance", color = Color(0xFFA78BFA), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        SettingRow("Dark theme", "Use a dark color scheme", isDarkMode, onDarkModeChange)
        if (error.isNotBlank()) {
            Spacer(Modifier.height(12.dp))
            Text(error, color = Color(0xFFF87171), fontSize = 13.sp)
        }
    }
}

@Composable
private fun SettingRow(title: String, description: String, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            Text(description, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
        }
        Switch(checked = enabled, onCheckedChange = onChange)
    }
}

@Composable
private fun StoriesScreen(db: FirebaseDatabase, currentUid: String, currentEmail: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val stories = remember { mutableStateListOf<Story>() }
    var pendingMedia by remember { mutableStateOf<Pair<String, Uri>?>(null) }
    var feedback by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var currentUsername by remember { mutableStateOf("") }
    val storiesRef = remember(db) { db.reference.child("stories") }
    val userRef = remember(db, currentUid) { db.reference.child("users").child(currentUid) }

    DisposableEffect(userRef) {
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                currentUsername = snapshot.child("username").stringValue()
                    ?: snapshot.child("displayName").stringValue()
                    ?: ""
            }
            override fun onCancelled(error: DatabaseError) { feedback = error.message }
        }
        userRef.addValueEventListener(listener)
        onDispose { userRef.removeEventListener(listener) }
    }

    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000)
            now = System.currentTimeMillis()
            stories.removeAll { it.expiresAt <= now }
        }
    }

    DisposableEffect(storiesRef) {
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val now = System.currentTimeMillis()
                val active = mutableListOf<Story>()
                snapshot.children.forEach { userStories ->
                    val ownerUid = userStories.key ?: return@forEach
                    userStories.children.forEach { item ->
                        val id = item.key ?: return@forEach
                        val expiresAt = item.child("expiresAt").longValue() ?: 0L
                        if (expiresAt <= now) {
                            item.ref.removeValue()
                            return@forEach
                        }
                        active.add(
                            Story(
                                id = id,
                                ownerUid = ownerUid,
                                ownerName = item.child("ownerName").stringValue() ?: "User",
                                mediaType = item.child("mediaType").stringValue() ?: "",
                                mediaData = item.child("mediaData").stringValue() ?: "",
                                createdAt = item.child("createdAt").longValue() ?: 0L,
                                expiresAt = expiresAt,
                                mediaUrl = item.child("mediaUrl").stringValue() ?: ""
                            )
                        )
                    }
                }
                stories.clear()
                stories.addAll(active.sortedByDescending { it.createdAt })
            }
            override fun onCancelled(error: DatabaseError) { feedback = error.message }
        }
        storiesRef.addValueEventListener(listener)
        onDispose { storiesRef.removeEventListener(listener) }
    }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            scope.launch {
                try {
                    val uploadUri = withContext(Dispatchers.IO) { compressPhotoForUpload(context, uri) }
                    pendingMedia = "image" to uploadUri
                    feedback = "Photo selected. Share it to post your 12-hour story."
                } catch (error: Exception) {
                    feedback = error.localizedMessage ?: "Unable to prepare the selected photo."
                }
            }
        }
    }
    val videoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            try {
                validateVideoSize(context, uri)
                pendingMedia = "video" to uri
                feedback = "Video selected. Share it to post your 12-hour story."
            } catch (error: IOException) {
                feedback = error.localizedMessage ?: "Unable to prepare the selected video."
            }
        }
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("← Back", color = Color(0xFFA78BFA), fontWeight = FontWeight.Bold) }
            Text("Stories", color = MaterialTheme.colorScheme.onBackground, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
        Text("Stories are visible to everyone and expire after 12 hours.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { imagePicker.launch("image/*") }) { Text("Add photo") }
            OutlinedButton(onClick = { videoPicker.launch("video/*") }) { Text("Add video") }
        }
        pendingMedia?.let { (type, _) ->
            Spacer(Modifier.height(8.dp))
            Button(
                enabled = !saving,
                onClick = {
                    val media = pendingMedia ?: return@Button
                    saving = true
                    val createdAt = System.currentTimeMillis()
                    uploadMedia(
                        media.second,
                        "stories/$currentUid/${UUID.randomUUID()}",
                        onSuccess = { mediaUrl ->
                            storiesRef.child(currentUid).push().setValue(
                                mapOf(
                                    "ownerName" to currentUsername.ifBlank { currentEmail.substringBefore('@') },
                                    "mediaType" to media.first,
                                    "mediaUrl" to mediaUrl,
                                    "createdAt" to createdAt,
                                    "expiresAt" to createdAt + STORY_LIFETIME_MS
                                )
                            ).addOnSuccessListener {
                                pendingMedia = null
                                feedback = "Your story is live for 12 hours."
                                saving = false
                            }.addOnFailureListener {
                                feedback = it.localizedMessage ?: "Unable to post story."
                                saving = false
                            }
                        },
                        onFailure = {
                            feedback = it
                            saving = false
                        }
                    )
                }
            ) { Text(if (saving) "Posting..." else "Share ${type}") }
        }
        if (feedback.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(feedback, color = if (feedback.contains("Unable")) Color(0xFFF87171) else Color(0xFFA78BFA), fontSize = 12.sp)
        }
        Spacer(Modifier.height(18.dp))
        Text("Recent stories", color = MaterialTheme.colorScheme.onBackground, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(stories.filter { it.expiresAt > now }, key = { "${it.ownerUid}_${it.id}" }) { story ->
                StoryCard(story, context)
            }
        }
    }
}

@Composable
private fun StoryCard(story: Story, context: Context) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(story.ownerName, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
            Text("Expires in ${((story.expiresAt - System.currentTimeMillis()).coerceAtLeast(0) / 3_600_000L)}h", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
            Spacer(Modifier.height(8.dp))
            if (story.mediaType == "image") {
                if (story.mediaUrl.isNotBlank()) {
                    RemotePhoto(story.mediaUrl, Modifier.fillMaxWidth().heightIn(max = 320.dp))
                } else {
                    Base64Photo(story.mediaData, Modifier.fillMaxWidth().heightIn(max = 320.dp))
                }
            } else {
                OutlinedButton(onClick = {
                    if (story.mediaUrl.isNotBlank()) openRemoteVideo(context, story.mediaUrl)
                    else openVideo(context, story.mediaData)
                }) {
                    Text("▶ Play story video", color = Color(0xFFA78BFA))
                }
            }
        }
    }
}

@Composable
private fun Base64Photo(encoded: String, modifier: Modifier = Modifier) {
    val bitmap = remember(encoded) {
        try {
            val bytes = Base64.decode(encoded, Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
        } catch (_: IllegalArgumentException) {
            null
        }
    }
    if (bitmap != null) {
        Image(bitmap, contentDescription = "Shared photo", contentScale = ContentScale.Crop, modifier = modifier.clip(RoundedCornerShape(10.dp)))
    } else {
        Text("Unable to display photo", color = Color(0xFFF87171), fontSize = 12.sp)
    }
}

@Composable
private fun RemotePhoto(url: String, modifier: Modifier = Modifier) {
    var bitmap by remember(url) { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    var failed by remember(url) { mutableStateOf(false) }
    LaunchedEffect(url) {
        try {
            bitmap = withContext(Dispatchers.IO) { downloadPhoto(url) }
        } catch (_: IOException) {
            failed = true
        }
    }
    when {
        bitmap != null -> Image(
            bitmap = bitmap!!,
            contentDescription = "Shared photo",
            contentScale = ContentScale.Crop,
            modifier = modifier.clip(RoundedCornerShape(10.dp))
        )
        failed -> Text("Unable to load photo.", color = Color(0xFFF87171), fontSize = 12.sp)
        else -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
    }
}

private fun downloadPhoto(url: String): androidx.compose.ui.graphics.ImageBitmap {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    openHttp(url).use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
        throw IOException("Unsupported image.")
    }
    var sampleSize = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sampleSize > 1024) sampleSize *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
    val bitmap = openHttp(url).use { BitmapFactory.decodeStream(it, null, options) }
        ?: throw IOException("Unable to decode image.")
    return bitmap.asImageBitmap()
}

private fun openHttp(url: String): java.io.InputStream {
    val connection = URL(url).openConnection() as HttpURLConnection
    connection.connectTimeout = 10_000
    connection.readTimeout = 15_000
    connection.instanceFollowRedirects = true
    return try {
        val stream = connection.inputStream
        object : FilterInputStream(stream) {
            override fun close() {
                try {
                    super.close()
                } finally {
                    connection.disconnect()
                }
            }
        }
    } catch (error: IOException) {
        connection.disconnect()
        throw error
    }
}

private fun openVideo(context: Context, encoded: String) {
    try {
        val bytes = Base64.decode(encoded, Base64.DEFAULT)
        val directory = File(context.cacheDir, "shared-media").apply { mkdirs() }
        val videoFile = File(directory, "video-${System.currentTimeMillis()}.mp4")
        FileOutputStream(videoFile).use { it.write(bytes) }
        val contentUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            videoFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(contentUri, "video/mp4")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent)
    } catch (error: Exception) {
        Toast.makeText(context, error.localizedMessage ?: "Unable to open video.", Toast.LENGTH_LONG).show()
    }
}

private fun openRemoteVideo(context: Context, url: String) {
    try {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse(url), "video/*")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent)
    } catch (error: Exception) {
        Toast.makeText(context, error.localizedMessage ?: "Unable to open video.", Toast.LENGTH_LONG).show()
    }
}

private fun validateVideoSize(context: Context, uri: Uri) {
    val size = context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length }
    if (size != null && size > MAX_MEDIA_BYTES) {
        throw IOException("Videos must be 5 MB or smaller.")
    }
}

@Composable
fun CrusireHomeApp(
    db: FirebaseDatabase,
    currentUid: String,
    currentEmail: String,
    isDarkMode: Boolean,
    onDarkModeChange: (Boolean) -> Unit,
    onSignOut: () -> Unit
) {
    var myRole by remember { mutableStateOf("user") }
    var activeChat by remember { mutableStateOf<ChatContact?>(null) }
    var showAdminScreen by remember { mutableStateOf(false) }
    var showProfileScreen by remember { mutableStateOf(false) }
    var showSettingsScreen by remember { mutableStateOf(false) }
    var showStoriesScreen by remember { mutableStateOf(false) }
    var sidebarExpanded by remember { mutableStateOf(false) }
    var showAddDialog by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    val contacts = remember { mutableStateListOf<ChatContact>() }
    val onlineUsers = remember { mutableStateListOf<String>() }

    DisposableEffect(db) {
        val presenceRef = db.reference.child("presence")
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                onlineUsers.clear()
                onlineUsers.addAll(snapshot.children.mapNotNull { user ->
                    user.key?.takeIf { user.child("online").booleanValue() == true }
                })
            }
            override fun onCancelled(error: DatabaseError) {}
        }
        presenceRef.addValueEventListener(listener)
        onDispose { presenceRef.removeEventListener(listener) }
    }

    LaunchedEffect(currentUid) {
        if (currentUid.isBlank()) return@LaunchedEffect
        val clean = currentEmail.trim()
        val ref = db.reference.child("users").child(currentUid)
        ref.child("uid").setValue(currentUid)
        ref.child("email").setValue(clean)
        ref.child("searchEmail").setValue(clean.lowercase())
    }

    DisposableEffect(currentUid) {
        if (currentUid.isBlank()) return@DisposableEffect onDispose {}
        val settingsRef = db.reference.child("users").child(currentUid).child("settings").child("onlineStatus")
        val presenceRef = db.reference.child("presence").child(currentUid)
        val connectedRef = db.reference.child(".info").child("connected")
        var onlineEnabled = true
        var connected = false
        fun updatePresence() {
            if (connected && onlineEnabled) {
                presenceRef.onDisconnect().setValue(
                    mapOf("online" to false, "lastSeen" to System.currentTimeMillis())
                )
                presenceRef.setValue(mapOf("online" to true, "lastSeen" to System.currentTimeMillis()))
            } else if (!onlineEnabled) {
                presenceRef.setValue(mapOf("online" to false, "lastSeen" to System.currentTimeMillis()))
            }
        }
        val settingsListener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                onlineEnabled = snapshot.booleanValue() ?: true
                updatePresence()
            }
            override fun onCancelled(error: DatabaseError) {}
        }
        val connectedListener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                connected = snapshot.booleanValue() == true
                updatePresence()
            }
            override fun onCancelled(error: DatabaseError) {}
        }
        settingsRef.addValueEventListener(settingsListener)
        connectedRef.addValueEventListener(connectedListener)
        onDispose {
            settingsRef.removeEventListener(settingsListener)
            connectedRef.removeEventListener(connectedListener)
            presenceRef.setValue(mapOf("online" to false, "lastSeen" to System.currentTimeMillis()))
        }
    }

    DisposableEffect(currentUid) {
        if (currentUid.isBlank()) return@DisposableEffect onDispose {}
        val roleRef = db.reference.child("users").child(currentUid).child("role")
        val roleListener = object : ValueEventListener {
            override fun onDataChange(s: DataSnapshot) { s.stringValue()?.let { if (it.isNotBlank()) myRole = it } }
            override fun onCancelled(e: DatabaseError) {}
        }
        roleRef.addValueEventListener(roleListener)

        val chatsRef = db.reference.child("user_chats").child(currentUid)
        val chatsListener = object : ValueEventListener {
            override fun onDataChange(s: DataSnapshot) {
                val list = mutableListOf<ChatContact>()
                for (c in s.children) {
                    val uid = c.key ?: continue
                    val em = c.child("email").stringValue() ?: "Unknown"
                    val last = c.child("lastMessage").stringValue() ?: "Tap to chat"
                    list.add(ChatContact(uid, em, last))
                }
                contacts.clear(); contacts.addAll(list)
            }
            override fun onCancelled(e: DatabaseError) {}
        }
        chatsRef.addValueEventListener(chatsListener)
        onDispose { roleRef.removeEventListener(roleListener); chatsRef.removeEventListener(chatsListener) }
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
            db,
            currentUid,
            currentEmail,
            onBack = { showProfileScreen = false },
            onOpenStories = {
                showProfileScreen = false
                showStoriesScreen = true
            }
        )
        return
    }

    if (showSettingsScreen) {
        BackHandler { showSettingsScreen = false }
        SettingsScreen(db, currentUid, isDarkMode, onDarkModeChange) { showSettingsScreen = false }
        return
    }

    if (showStoriesScreen) {
        BackHandler { showStoriesScreen = false }
        StoriesScreen(db, currentUid, currentEmail) { showStoriesScreen = false }
        return
    }

    val opened = activeChat
    if (opened != null) {
        BackHandler { activeChat = null }
        DirectChatScreen(db, currentUid, currentEmail, opened) { activeChat = null }
        return
    }

    val filtered = remember(contacts.size, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) contacts.toList()
        else contacts.filter { it.email.lowercase().contains(q) || it.lastMessage.lowercase().contains(q) }
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
      Column(Modifier.fillMaxSize().padding(start = 56.dp)) {
        Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(horizontal = 12.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.weight(1f)) {
                Text("CRUSIRE", color = Color(0xFF8B5CF6), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text("$currentEmail • $myRole", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp, maxLines = 1)
            }
            // Secret Admin Button
            if (myRole == "admin") {
                Button(
                    onClick = { showAdminScreen = true },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEF4444)),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                ) { Text("Admin", fontSize = 12.sp, color = Color.White) }
                Spacer(Modifier.width(6.dp))
            }
            TextButton(onClick = { showProfileScreen = true }) {
                Text("Profile", color = Color(0xFFA78BFA), fontSize = 12.sp)
            }
            Button(onClick = { showAddDialog = true }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)) { Text("+ Add", fontSize = 12.sp) }
            Spacer(Modifier.width(4.dp))
            TextButton(onClick = onSignOut) { Text("Out", color = Color(0xFFA78BFA), fontSize = 12.sp) }
        }

        OutlinedTextField(value = searchQuery, onValueChange = { searchQuery = it }, placeholder = { Text("Search people or chats...") }, singleLine = true, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp))

        if (filtered.isEmpty()) {
            Column(Modifier.weight(1f).fillMaxWidth().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text(if (contacts.isEmpty()) "No people added yet" else "No matching chats", color = MaterialTheme.colorScheme.onBackground, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text("Tap + Add to search by email and start a private chat.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                Spacer(Modifier.height(16.dp))
                Button(onClick = { showAddDialog = true }) { Text("+ Add People") }
            }
        } else {
            LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(filtered, key = { it.uid }) { contact ->
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().clickable { activeChat = contact }) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(42.dp).clip(CircleShape).background(Color(0xFF8B5CF6)), contentAlignment = Alignment.Center) {
                                Text(contact.email.firstOrNull()?.uppercase() ?: "?", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(contact.email, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                                Text(
                                    if (contact.uid in onlineUsers) "Online · ${contact.lastMessage}" else contact.lastMessage,
                                    color = if (contact.uid in onlineUsers) Color(0xFF16A34A) else MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 12.sp,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    Column(
        Modifier
            .align(Alignment.CenterStart)
            .fillMaxHeight()
            .width(if (sidebarExpanded) 196.dp else 56.dp)
            .background(if (isDarkMode) Color(0xCC202838) else Color(0xE6FFFFFF), RoundedCornerShape(topEnd = 18.dp, bottomEnd = 18.dp))
            .border(1.dp, Color(0x66D9E7FF), RoundedCornerShape(topEnd = 18.dp, bottomEnd = 18.dp))
            .padding(horizontal = 4.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        TextButton(onClick = { sidebarExpanded = !sidebarExpanded }) {
            Text(if (sidebarExpanded) "‹" else "☰", color = MaterialTheme.colorScheme.onSurface, fontSize = 21.sp)
        }
        if (sidebarExpanded) {
            Text("CRUSIRE", color = Color(0xFFA78BFA), fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Spacer(Modifier.height(18.dp))
            TextButton(onClick = { sidebarExpanded = false }) { Text("Chats", color = MaterialTheme.colorScheme.onSurface) }
            TextButton(onClick = { sidebarExpanded = false; showProfileScreen = true }) { Text("Profile", color = MaterialTheme.colorScheme.onSurface) }
            TextButton(onClick = { sidebarExpanded = false; showStoriesScreen = true }) { Text("Stories", color = MaterialTheme.colorScheme.onSurface) }
            TextButton(onClick = { sidebarExpanded = false; showSettingsScreen = true }) { Text("Settings", color = MaterialTheme.colorScheme.onSurface) }
        }
    }
    }

    if (showAddDialog) {
        AddPersonDialog(db, currentUid, currentEmail, { showAddDialog = false }) { contact ->
            showAddDialog = false; activeChat = contact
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
                    val em = c.child("email").stringValue() ?: "Unknown"
                    val rl = c.child("role").stringValue() ?: "user"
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
                    val em = c.child("actorEmail").stringValue() ?: "Unknown"
                    val rsn = c.child("reason").stringValue() ?: "Rule Violation"
                    val dtl = c.child("detail").stringValue() ?: ""
                    val ts = c.child("timestamp").longValue() ?: 0L
                    list.add(RuleViolation(id, em, rsn, dtl, ts))
                }
                violations.clear(); violations.addAll(list.reversed())
            }
            override fun onCancelled(e: DatabaseError) {}
        }
        violRef.addValueEventListener(violListener)
        onDispose { usersRef.removeEventListener(usersListener); violRef.removeEventListener(violListener) }
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("← Back", color = Color(0xFF8B5CF6), fontWeight = FontWeight.Bold) }
            Text("Admin Monitor", color = MaterialTheme.colorScheme.onSurface, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { Text("Rule Violations (${violations.size})", color = Color(0xFFF87171), fontSize = 16.sp, fontWeight = FontWeight.Bold) }
            if (violations.isEmpty()) {
                item { Text("No rule violations detected yet.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp) }
            } else {
                items(violations, key = { it.id }) { v ->
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Text(v.reason, color = Color(0xFFF87171), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Text("User: ${v.actorEmail}", color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp)
                            Text("Message: ${v.detail}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(10.dp)); Text("All Users (${users.size})", color = Color(0xFFA78BFA), fontSize = 16.sp, fontWeight = FontWeight.Bold) }
            items(users, key = { it.uid }) { u ->
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(u.email, color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Text(u.role, color = Color(0xFFA78BFA), fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
fun AddPersonDialog(db: FirebaseDatabase, currentUid: String, currentEmail: String, onDismiss: () -> Unit, onPersonSelected: (ChatContact) -> Unit) {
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
                    if (uid == currentUid) continue
                    val em = c.child("email").stringValue() ?: continue
                    val rl = c.child("role").stringValue() ?: "user"
                    results.add(UserProfile(uid, em, rl))
                }
                status = if (results.isEmpty()) "No user found for \"$q\"." else ""
            }
            .addOnFailureListener { searching = false; status = it.localizedMessage ?: "Search failed" }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text("Add People to Chat", color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                OutlinedTextField(value = query, onValueChange = { query = it; searchUsers(it) }, placeholder = { Text("Search by email...") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(10.dp))
                if (searching) Text("Searching...", color = Color(0xFFA78BFA), fontSize = 13.sp)
                else if (status.isNotEmpty()) Text(status, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 220.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(results, key = { it.uid }) { user ->
                        Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background, RoundedCornerShape(10.dp)).padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(Modifier.weight(1f)) {
                                Text(user.email, color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp)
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
fun DirectChatScreen(db: FirebaseDatabase, currentUid: String, currentEmail: String, otherUser: ChatContact, onBack: () -> Unit) {
    val chatId = remember(currentUid, otherUser.uid) { buildChatId(currentUid, otherUser.uid) }
    var draft by remember { mutableStateOf("") }
    var editingMessageId by remember { mutableStateOf<String?>(null) }
    var actionMenuMessageId by remember { mutableStateOf<String?>(null) }
    var pendingDeleteMessage by remember { mutableStateOf<DirectMessage?>(null) }
    var showSearch by remember { mutableStateOf(false) }
    var msgQuery by remember { mutableStateOf("") }
    var photosEnabled by remember { mutableStateOf(true) }
    var videosEnabled by remember { mutableStateOf(true) }
    var readReceiptsEnabled by remember { mutableStateOf(true) }
    val messages = remember { mutableStateListOf<DirectMessage>() }
    val olderMessages = remember { mutableStateListOf<DirectMessage>() }
    var hasOlderMessages by remember { mutableStateOf(false) }
    var loadingOlderMessages by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var mediaBusy by remember { mutableStateOf(false) }
    var mediaFeedback by remember { mutableStateOf("") }
    val settingsRef = remember(db, currentUid) { db.reference.child("users").child(currentUid).child("settings") }

    DisposableEffect(settingsRef) {
        val settingsListener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                photosEnabled = snapshot.child("photoSharing").booleanValue() ?: true
                videosEnabled = snapshot.child("videoSharing").booleanValue() ?: true
                readReceiptsEnabled = snapshot.child("readReceipts").booleanValue() ?: true
            }
            override fun onCancelled(error: DatabaseError) { mediaFeedback = error.message }
        }
        settingsRef.addValueEventListener(settingsListener)
        onDispose { settingsRef.removeEventListener(settingsListener) }
    }

    fun sendMedia(type: String, uri: Uri) {
        if ((type == "image" && !photosEnabled) || (type == "video" && !videosEnabled)) {
            mediaFeedback = "This media type is disabled in Settings."
            mediaBusy = false
            return
        }
        val messageRef = db.reference.child("direct_messages").child(chatId).push()
        val timestamp = System.currentTimeMillis()
        mediaBusy = true
        mediaFeedback = ""
        uploadMedia(
            uri,
            "chat_media/$chatId/${messageRef.key ?: UUID.randomUUID()}",
            onSuccess = { mediaUrl ->
                messageRef.setValue(
                    mapOf(
                        "senderUid" to currentUid,
                        "senderEmail" to currentEmail,
                        "text" to "",
                        "mediaType" to type,
                        "mediaUrl" to mediaUrl,
                        "timestamp" to timestamp,
                        "readBy" to mapOf(currentUid to true)
                    )
                ).addOnSuccessListener {
                    db.reference.child("user_chats").child(currentUid).child(otherUser.uid).child("lastMessage")
                        .setValue(if (type == "image") "Photo" else "Video")
                    db.reference.child("user_chats").child(otherUser.uid).child(currentUid).child("lastMessage")
                        .setValue(if (type == "image") "Photo" else "Video")
                    mediaBusy = false
                }.addOnFailureListener {
                    mediaFeedback = it.localizedMessage ?: "Unable to send media."
                    mediaBusy = false
                }
            },
            onFailure = {
                mediaFeedback = it
                mediaBusy = false
            }
        )
    }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            mediaBusy = true
            scope.launch {
                try {
                    val uploadUri = withContext(Dispatchers.IO) { compressPhotoForUpload(context, uri) }
                    sendMedia("image", uploadUri)
                } catch (error: Exception) {
                    mediaFeedback = error.localizedMessage ?: "Unable to prepare photo."
                    mediaBusy = false
                }
            }
        }
    }
    val videoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            try {
                validateVideoSize(context, uri)
                sendMedia("video", uri)
            } catch (error: IOException) {
                mediaFeedback = error.localizedMessage ?: "Unable to prepare video."
            }
        }
    }

    DisposableEffect(chatId, readReceiptsEnabled) {
        val ref = db.reference.child("direct_messages").child(chatId).limitToLast(CHAT_PAGE_SIZE)
        val listener = object : ValueEventListener {
            override fun onDataChange(s: DataSnapshot) {
                val latest = parseMessages(s, currentUid, readReceiptsEnabled)
                messages.clear()
                messages.addAll(latest)
                hasOlderMessages = s.childrenCount >= CHAT_PAGE_SIZE
            }
            override fun onCancelled(e: DatabaseError) {}
        }
        ref.addValueEventListener(listener)
        onDispose { ref.removeEventListener(listener) }
    }

    fun loadOlderMessages() {
        val oldestId = olderMessages.firstOrNull()?.id ?: messages.firstOrNull()?.id ?: return
        if (loadingOlderMessages || !hasOlderMessages) return
        loadingOlderMessages = true
        db.reference.child("direct_messages").child(chatId)
            .orderByKey()
            .endAt(oldestId)
            .limitToLast(CHAT_PAGE_SIZE + 1)
            .get()
            .addOnSuccessListener { snapshot ->
                val page = parseMessages(snapshot, currentUid, readReceiptsEnabled)
                val existingIds = olderMessages.mapTo(mutableSetOf()) { it.id }
                existingIds.addAll(messages.map { it.id })
                val additional = page.filter { it.id != oldestId && it.id !in existingIds }
                olderMessages.addAll(0, additional)
                hasOlderMessages = additional.isNotEmpty() && page.size >= CHAT_PAGE_SIZE + 1
                loadingOlderMessages = false
            }
            .addOnFailureListener {
                mediaFeedback = it.localizedMessage ?: "Unable to load older messages."
                loadingOlderMessages = false
            }
    }

    val q = if (showSearch) msgQuery.trim().lowercase() else ""
    val allMessages = (olderMessages + messages).distinctBy { it.id }.sortedBy { it.timestamp }
    val visible = if (q.isEmpty()) allMessages else allMessages.filter { it.text.lowercase().contains(q) }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(horizontal = 12.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                TextButton(onClick = onBack) { Text("<- Back", color = Color(0xFF8B5CF6), fontWeight = FontWeight.Bold) }
                Text(otherUser.email, color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
            TextButton(onClick = { showSearch = !showSearch; if (!showSearch) msgQuery = "" }) {
                Text(if (showSearch) "Done" else "Search", color = Color(0xFFA78BFA), fontSize = 13.sp)
            }
        }
        if (showSearch) {
            OutlinedTextField(value = msgQuery, onValueChange = { msgQuery = it }, placeholder = { Text("Search in chat") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp))
        }
        if (hasOlderMessages) {
            TextButton(
                onClick = ::loadOlderMessages,
                enabled = !loadingOlderMessages,
                modifier = Modifier.align(Alignment.CenterHorizontally)
            ) {
                Text(if (loadingOlderMessages) "Loading..." else "Load older messages")
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(visible, key = { it.id }) { msg ->
                val mine = msg.senderUid == currentUid
                Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
                    Card(colors = CardDefaults.cardColors(containerColor = if (mine) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(14.dp)) {
                    Column(Modifier.padding(12.dp)) {
                        when (msg.mediaType) {
                            "image" -> if (photosEnabled) {
                                if (msg.mediaUrl.isNotBlank()) {
                                    RemotePhoto(msg.mediaUrl, Modifier.widthIn(max = 240.dp).heightIn(max = 280.dp))
                                } else {
                                    Base64Photo(msg.mediaData, Modifier.widthIn(max = 240.dp).heightIn(max = 280.dp))
                                }
                            }
                                else Text("Photo sharing is disabled.", color = if (mine) Color.White else MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
                            "video" -> if (videosEnabled) TextButton(onClick = {
                                if (msg.mediaUrl.isNotBlank()) openRemoteVideo(context, msg.mediaUrl)
                                else openVideo(context, msg.mediaData)
                            }) {
                                Text("▶ Video attachment", color = if (mine) Color.White else MaterialTheme.colorScheme.primary)
                            } else Text("Video sharing is disabled.", color = if (mine) Color.White else MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
                        }
                        if (msg.text.isNotBlank()) {
                            Text(msg.text, color = if (mine) Color.White else MaterialTheme.colorScheme.onSurface, fontSize = 15.sp)
                            if (msg.edited) {
                                Text("Edited", color = if (mine) Color(0xFFD8CCFF) else MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
                            }
                            if (mine) {
                                Box {
                                    TextButton(
                                        onClick = { actionMenuMessageId = msg.id },
                                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                                    ) {
                                        Text("•••", color = if (mine) Color.White else MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
                                    }
                                    DropdownMenu(
                                        expanded = actionMenuMessageId == msg.id,
                                        onDismissRequest = { actionMenuMessageId = null }
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text("Edit") },
                                            onClick = {
                                                draft = msg.text
                                                editingMessageId = msg.id
                                                actionMenuMessageId = null
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Delete") },
                                            onClick = {
                                                pendingDeleteMessage = msg
                                                actionMenuMessageId = null
                                            }
                                        )
                                    }
                                }
                            }
                        }
                        if (mine && readReceiptsEnabled) {
                            Text(
                                if (msg.readBy[otherUser.uid] == true) "Read" else "Sent",
                                color = Color(0xFFD8CCFF),
                                fontSize = 10.sp
                            )
                        }
                    }
                    }
                }
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (photosEnabled) {
                TextButton(onClick = { imagePicker.launch("image/*") }, enabled = !mediaBusy) { Text("Photo", color = Color(0xFFA78BFA), fontSize = 11.sp) }
            }
            if (videosEnabled) {
                TextButton(onClick = { videoPicker.launch("video/*") }, enabled = !mediaBusy) { Text("Video", color = Color(0xFFA78BFA), fontSize = 11.sp) }
            }
            if (editingMessageId != null) {
                TextButton(onClick = { editingMessageId = null; draft = "" }) {
                    Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
                }
            }
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                placeholder = { Text(if (editingMessageId == null) "Message" else "Edit message") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            Button(onClick = {
                val clean = draft.trim()
                val messageBeingEdited = editingMessageId
                if (messageBeingEdited != null) {
                    if (clean.isEmpty()) {
                        mediaFeedback = "Message cannot be empty."
                    } else {
                        db.reference.child("direct_messages").child(chatId).child(messageBeingEdited)
                            .updateChildren(mapOf("text" to clean, "edited" to true, "timestamp" to System.currentTimeMillis()))
                            .addOnSuccessListener {
                                db.reference.child("user_chats").child(currentUid).child(otherUser.uid).child("lastMessage")
                                    .setValue("Message updated")
                                db.reference.child("user_chats").child(otherUser.uid).child(currentUid).child("lastMessage")
                                    .setValue("Message updated")
                                editingMessageId = null
                                draft = ""
                                mediaFeedback = ""
                            }
                            .addOnFailureListener {
                                mediaFeedback = it.localizedMessage ?: "Unable to edit message."
                            }
                    }
                } else if (clean.isNotEmpty() && currentUid.isNotBlank() && otherUser.uid.isNotBlank()) {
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
                            "timestamp" to System.currentTimeMillis(),
                            "readBy" to mapOf(currentUid to true)
                        )
                    )
                    db.reference.child("user_chats").child(currentUid).child(otherUser.uid).child("lastMessage").setValue(clean)
                    db.reference.child("user_chats").child(otherUser.uid).child(currentUid).child("lastMessage").setValue(clean)
                    draft = ""
                }
            }) {
                Text(if (editingMessageId == null) "Send" else "Save")
            }
        }
        if (mediaFeedback.isNotBlank()) {
            Text(mediaFeedback, color = Color(0xFFF87171), fontSize = 12.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
        }
    }
    pendingDeleteMessage?.let { message ->
        AlertDialog(
            onDismissRequest = { pendingDeleteMessage = null },
            title = { Text("Delete message?") },
            text = { Text("This text message will be removed for both people in this chat.") },
            confirmButton = {
                TextButton(onClick = {
                    db.reference.child("direct_messages").child(chatId).child(message.id).removeValue()
                        .addOnSuccessListener {
                            db.reference.child("user_chats").child(currentUid).child(otherUser.uid).child("lastMessage")
                                .setValue("Message deleted")
                            db.reference.child("user_chats").child(otherUser.uid).child(currentUid).child("lastMessage")
                                .setValue("Message deleted")
                            pendingDeleteMessage = null
                            if (editingMessageId == message.id) {
                                editingMessageId = null
                                draft = ""
                            }
                        }
                        .addOnFailureListener {
                            mediaFeedback = it.localizedMessage ?: "Unable to delete message."
                            pendingDeleteMessage = null
                        }
                }) { Text("Delete", color = Color(0xFFDC2626)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteMessage = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun ProfileScreen(
    db: FirebaseDatabase,
    currentUid: String,
    currentEmail: String,
    onBack: () -> Unit,
    onOpenStories: () -> Unit
) {
    var displayName by remember(currentUid) {
        mutableStateOf(currentEmail.substringBefore('@').ifBlank { "user" })
    }
    var photoBase64 by remember(currentUid) { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var processingPhoto by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf("") }
    var feedbackIsError by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val userRef = remember(db, currentUid) { db.reference.child("users").child(currentUid) }

    DisposableEffect(userRef) {
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                (snapshot.child("username").stringValue()
                    ?: snapshot.child("displayName").stringValue())
                    ?.takeIf { it.isNotBlank() }
                    ?.let { displayName = it }
                photoBase64 = snapshot.child("photoBase64").stringValue()
            }

            override fun onCancelled(error: DatabaseError) {
                feedback = error.message
                feedbackIsError = true
            }
        }
        userRef.addValueEventListener(listener)
        onDispose { userRef.removeEventListener(listener) }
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
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) {
                Text("<- Back", color = Color(0xFFA78BFA), fontWeight = FontWeight.Bold)
            }
            Text("Profile", color = MaterialTheme.colorScheme.onBackground, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(24.dp))
        Box(
            Modifier
                .size(112.dp)
                .clip(CircleShape)
                .background(Color(0xFF8B5CF6))
                .border(2.dp, Color(0xFFA78BFA), CircleShape)
                .clickable {
                    photoPicker.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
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
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surface)
                    .border(2.dp, MaterialTheme.colorScheme.background, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Text("Edit", color = MaterialTheme.colorScheme.onSurface, fontSize = 9.sp, fontWeight = FontWeight.Bold)
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(
            if (processingPhoto) "Loading photo..." else "Tap the avatar to change your photo",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 13.sp
        )
        Spacer(Modifier.height(24.dp))
        OutlinedButton(onClick = onOpenStories, modifier = Modifier.fillMaxWidth()) {
            Text("Add or view stories", color = Color(0xFFA78BFA))
        }
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = displayName,
            onValueChange = {
                displayName = it
                feedback = ""
            },
            label = { Text("Username") },
            singleLine = true,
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
                    mapOf(
                        "username" to trimmedName,
                        "displayName" to trimmedName,
                        "photoBase64" to photoBase64
                    )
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

private fun compressPhotoForUpload(context: Context, uri: Uri): Uri {
    val encodedPhoto = encodeProfilePhoto(context.contentResolver, uri)
    val bytes = Base64.decode(encodedPhoto, Base64.NO_WRAP)
    val directory = File(context.cacheDir, "shared-media").apply { mkdirs() }
    val imageFile = File(directory, "photo-${UUID.randomUUID()}.jpg")
    FileOutputStream(imageFile).use { it.write(bytes) }
    return FileProvider.getUriForFile(
        context,
        "${context.packageName}.fileprovider",
        imageFile
    )
}
