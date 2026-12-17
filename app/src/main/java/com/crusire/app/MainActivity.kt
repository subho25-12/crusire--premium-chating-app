package com.crusire.app

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.util.Base64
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ValueEventListener
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.Dispatchers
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
    val timestamp: Long
)
private data class UserProfile(val uid: String, val email: String, val role: String)
private data class RuleViolation(
    val id: String,
    val actorEmail: String,
    val reason: String,
    val detail: String,
    val timestamp: Long
)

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
                    if (currentUser == null) {
                        AuthScreen(auth, db) { currentUser = auth.currentUser }
                    } else {
                        CrusireHomeApp(db, currentUser?.uid ?: "", currentUser?.email ?: "user") {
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
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var statusText by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }
    fun syncUser(uid: String, raw: String) {
        val clean = raw.trim()
        val ref = db.reference.child("users").child(uid)
        ref.child("uid").setValue(uid)
        ref.child("email").setValue(clean)
        ref.child("searchEmail").setValue(clean.lowercase())
        ref.child("role").get().addOnSuccessListener { if (!it.exists()) ref.child("role").setValue("user") }
    }

    Column(Modifier.fillMaxSize().background(Color(0xFF0B0D12)).padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text("CRUSIRE", color = Color(0xFF8B5CF6), fontSize = 32.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text("Sign in or create your account", color = Color(0xFF9CA3AF), fontSize = 14.sp)
        Spacer(Modifier.height(24.dp))
        OutlinedTextField(value = email, onValueChange = { email = it }, label = { Text("Email") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(value = password, onValueChange = { password = it }, label = { Text("Password (6+ chars)") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(20.dp))
        Button(onClick = {
            if (email.isBlank() || password.length < 6) { statusText = "Enter valid email and 6+ char password."; return@Button }
            isLoading = true; statusText = ""
            auth.signInWithEmailAndPassword(email.trim(), password)
                .addOnSuccessListener { res -> res.user?.uid?.let { syncUser(it, email) }; isLoading = false; onAuthSuccess() }
                .addOnFailureListener { isLoading = false; statusText = it.localizedMessage ?: "Sign in failed" }
        }, enabled = !isLoading, modifier = Modifier.fillMaxWidth()) { Text("Sign In") }
        Spacer(Modifier.height(10.dp))
        OutlinedButton(onClick = {
            if (email.isBlank() || password.length < 6) { statusText = "Enter valid email and 6+ char password."; return@OutlinedButton }
            isLoading = true; statusText = ""
            auth.createUserWithEmailAndPassword(email.trim(), password)
                .addOnSuccessListener { res -> res.user?.uid?.let { syncUser(it, email) }; isLoading = false; onAuthSuccess() }
                .addOnFailureListener { isLoading = false; statusText = it.localizedMessage ?: "Sign up failed" }
        }, enabled = !isLoading, modifier = Modifier.fillMaxWidth()) { Text("Create Account") }
        if (statusText.isNotEmpty()) { Spacer(Modifier.height(14.dp)); Text(statusText, color = Color(0xFFF87171), fontSize = 13.sp) }
    }
}
@Composable
fun CrusireHomeApp(db: FirebaseDatabase, currentUid: String, currentEmail: String, onSignOut: () -> Unit) {
    var myRole by remember { mutableStateOf("user") }
    var activeChat by remember { mutableStateOf<ChatContact?>(null) }
    var showAdminScreen by remember { mutableStateOf(false) }
    var showProfileScreen by remember { mutableStateOf(false) }
    var showAddDialog by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    val contacts = remember { mutableStateListOf<ChatContact>() }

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
        ProfileScreen(db, currentUid, currentEmail) { showProfileScreen = false }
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

    Column(Modifier.fillMaxSize().background(Color(0xFF0B0D12))) {
        Row(Modifier.fillMaxWidth().background(Color(0xFF151922)).padding(horizontal = 12.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.weight(1f)) {
                Text("CRUSIRE", color = Color(0xFF8B5CF6), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text("$currentEmail • $myRole", color = Color(0xFF9CA3AF), fontSize = 11.sp, maxLines = 1)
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
            Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text(if (contacts.isEmpty()) "No people added yet" else "No matching chats", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text("Tap + Add to search by email and start a private chat.", color = Color(0xFF9CA3AF), fontSize = 13.sp)
                Spacer(Modifier.height(16.dp))
                Button(onClick = { showAddDialog = true }) { Text("+ Add People") }
            }
        } else {
            LazyColumn(Modifier.fillMaxSize().padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(filtered, key = { it.uid }) { contact ->
                    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF151922)), shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().clickable { activeChat = contact }) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(42.dp).clip(CircleShape).background(Color(0xFF8B5CF6)), contentAlignment = Alignment.Center) {
                                Text(contact.email.firstOrNull()?.uppercase() ?: "?", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(contact.email, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                                Text(contact.lastMessage, color = Color(0xFF9CA3AF), fontSize = 12.sp, maxLines = 1)
                            }
                        }
                    }
                }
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
fun DirectChatScreen(db: FirebaseDatabase, currentUid: String, currentEmail: String, otherUser: ChatContact, onBack: () -> Unit) {
    val chatId = remember(currentUid, otherUser.uid) { buildChatId(currentUid, otherUser.uid) }
    var draft by remember { mutableStateOf("") }
    var showSearch by remember { mutableStateOf(false) }
    var msgQuery by remember { mutableStateOf("") }
    val messages = remember { mutableStateListOf<DirectMessage>() }

    DisposableEffect(chatId) {
        val ref = db.reference.child("direct_messages").child(chatId).limitToLast(100)
        val listener = object : ValueEventListener {
            override fun onDataChange(s: DataSnapshot) {
                val list = mutableListOf<DirectMessage>()
                for (c in s.children) {
                    val id = c.key ?: continue
                    val sUid = c.child("senderUid").getValue(String::class.java) ?: ""
                    val sEm = c.child("senderEmail").getValue(String::class.java) ?: ""
                    val tx = c.child("text").getValue(String::class.java) ?: ""
                    val ts = c.child("timestamp").getValue(Long::class.java) ?: 0L
                    if (tx.isNotBlank()) list.add(DirectMessage(id, sUid, sEm, tx, ts))
                }
                messages.clear(); messages.addAll(list)
            }
            override fun onCancelled(e: DatabaseError) {}
        }
        ref.addValueEventListener(listener)
        onDispose { ref.removeEventListener(listener) }
    }

    val visible = remember(messages.size, msgQuery, showSearch) {
        val q = if (showSearch) msgQuery.trim().lowercase() else ""
        if (q.isEmpty()) messages.toList() else messages.filter { it.text.lowercase().contains(q) }
    }

    Column(Modifier.fillMaxSize().background(Color(0xFF0B0D12))) {
        Row(Modifier.fillMaxWidth().background(Color(0xFF151922)).padding(horizontal = 12.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                TextButton(onClick = onBack) { Text("<- Back", color = Color(0xFF8B5CF6), fontWeight = FontWeight.Bold) }
                Text(otherUser.email, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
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
                    Card(colors = CardDefaults.cardColors(containerColor = if (mine) Color(0xFF8B5CF6) else Color(0xFF151922)), shape = RoundedCornerShape(14.dp)) {
                        Column(Modifier.padding(12.dp)) { Text(msg.text, color = Color.White, fontSize = 15.sp) }
                    }
                }
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF151922))
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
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
                            "timestamp" to System.currentTimeMillis()
                        )
                    )
                    db.reference.child("user_chats").child(currentUid).child(otherUser.uid).child("lastMessage").setValue(clean)
                    db.reference.child("user_chats").child(otherUser.uid).child(currentUid).child("lastMessage").setValue(clean)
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
    onBack: () -> Unit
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
                snapshot.child("displayName").getValue(String::class.java)
                    ?.takeIf { it.isNotBlank() }
                    ?.let { displayName = it }
                photoBase64 = snapshot.child("photoBase64").getValue(String::class.java)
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
            .background(Color(0xFF0B0D12))
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) {
                Text("<- Back", color = Color(0xFFA78BFA), fontWeight = FontWeight.Bold)
            }
            Text("Profile", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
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
                    .background(Color(0xFF151922))
                    .border(2.dp, Color(0xFF0B0D12), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Text("Edit", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(
            if (processingPhoto) "Loading photo..." else "Tap the avatar to change your photo",
            color = Color(0xFF9CA3AF),
            fontSize = 13.sp
        )
        Spacer(Modifier.height(24.dp))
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
                    mapOf("displayName" to trimmedName, "photoBase64" to photoBase64)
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
