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
                        Text("Firebase is not initialized. Check google-services.json.", color = Color(0xFFF87171))
                    }
                } else if (user == null) {
                    AuthScreen(auth, db) { user = auth.currentUser }
                } else {
                    val signedInUser = user!!
                    CrusireHomeApp(db, signedInUser) {
                        auth.signOut()
                        user = null
                    }
                }
            }
        }
    }
}

@Composable
private fun AuthScreen(auth: FirebaseAuth, db: FirebaseDatabase, onAuthSuccess: () -> Unit) {
    var identifier by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var registering by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }

    fun finishRegistration(user: FirebaseUser, displayName: String, recoveryEmail: String) {
        val key = displayName.trim().lowercase(Locale.ROOT)
        val usernameRef = db.reference.child("usernames").child(key)
        usernameRef.runTransaction(object : Transaction.Handler {
            override fun doTransaction(data: MutableData): Transaction.Result {
                if (data.value != null) return Transaction.abort()
                data.value = user.uid
                return Transaction.success(data)
            }

            override fun onComplete(error: DatabaseError?, committed: Boolean, snapshot: DataSnapshot?) {
                if (error != null || !committed) {
                    user.delete().addOnCompleteListener {
                        loading = false
                        status = error?.message ?: "That username is already taken."
                    }
                    return
                }
                val profile = mapOf(
                    "uid" to user.uid,
                    "username" to displayName.trim(),
                    "searchUsername" to key,
                    "email" to recoveryEmail.trim(),
                    "searchEmail" to recoveryEmail.trim().lowercase(Locale.ROOT)
                )
                db.reference.child("users").child(user.uid).updateChildren(profile)
                    .addOnSuccessListener { loading = false; onAuthSuccess() }
                    .addOnFailureListener { loading = false; status = it.localizedMessage ?: "Profile setup failed." }
            }
        })
    }

    Column(
        Modifier.fillMaxSize().background(Background).padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("CRUSIRE", color = Accent, fontSize = 32.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text("Private conversations, beautifully simple", color = Color(0xFF9CA3AF), fontSize = 14.sp)
        Spacer(Modifier.height(24.dp))
        if (registering) {
            OutlinedTextField(username, { username = it }, label = { Text("Username") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(email, { email = it }, label = { Text("Recovery email") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        } else {
            OutlinedTextField(identifier, { identifier = it }, label = { Text("Email or username") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        }
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(password, { password = it }, label = { Text("Password (6+ chars)") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(18.dp))
        Button(
            enabled = !loading,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                val cleanPassword = password
                if (cleanPassword.length < 6) {
                    status = "Password must contain at least 6 characters."
                } else if (registering) {
                    val cleanUsername = username.trim()
                    val cleanEmail = email.trim()
                    if (!cleanUsername.matches(Regex("[A-Za-z0-9_]{3,24}")) || !cleanEmail.contains("@")) {
                        status = "Enter a 3–24 character username and valid recovery email."
                    } else {
                        loading = true
                        auth.createUserWithEmailAndPassword(cleanEmail, cleanPassword)
                            .addOnSuccessListener { result ->
                                val createdUser = result.user
                                if (createdUser == null) {
                                    loading = false
                                    status = "Account was created but could not be loaded."
                                } else finishRegistration(createdUser, cleanUsername, cleanEmail)
                            }
                            .addOnFailureListener { loading = false; status = it.localizedMessage ?: "Registration failed." }
                    }
                } else if (identifier.contains("@")) {
                    loading = true
                    auth.signInWithEmailAndPassword(identifier.trim(), cleanPassword)
                        .addOnSuccessListener { loading = false; onAuthSuccess() }
                        .addOnFailureListener { loading = false; status = it.localizedMessage ?: "Sign in failed." }
                } else if (!identifier.trim().matches(Regex("[A-Za-z0-9_]{3,24}"))) {
                    status = "Enter a valid username or email."
                } else {
                    loading = true
                    FirebaseFunctions.getInstance(FUNCTIONS_REGION)
                        .getHttpsCallable("signInWithUsername")
                        .call(mapOf("username" to identifier.trim().lowercase(Locale.ROOT), "password" to cleanPassword))
                        .addOnSuccessListener { result ->
                            val token = (result.data as? Map<*, *>)?.get("customToken") as? String
                            if (token.isNullOrBlank()) {
                                loading = false
                                status = "Username sign-in service returned an invalid response."
                            } else auth.signInWithCustomToken(token)
                                .addOnSuccessListener { loading = false; onAuthSuccess() }
                                .addOnFailureListener { loading = false; status = it.localizedMessage ?: "Username sign in failed." }
                        }
                        .addOnFailureListener { loading = false; status = it.localizedMessage ?: "Username sign-in service is not deployed." }
                }
            }
        ) { Text(if (registering) "Create account" else "Sign in") }
        TextButton(onClick = { registering = !registering; status = "" }) {
            Text(if (registering) "Already have an account? Sign in" else "Create a CRUSIRE account", color = Color(0xFFA78BFA))
        }
        if (!registering) {
            TextButton(
                enabled = !loading && identifier.contains("@"),
                onClick = {
                    auth.sendPasswordResetEmail(identifier.trim())
                        .addOnSuccessListener { status = "Password reset email sent." }
                        .addOnFailureListener { status = it.localizedMessage ?: "Could not send reset email." }
                }
            ) { Text("Send recovery email", color = Color(0xFF9CA3AF)) }
        }
        if (status.isNotBlank()) Text(status, color = Color(0xFFF87171), fontSize = 13.sp)
    }
}

@Composable
private fun CrusireHomeApp(db: FirebaseDatabase, user: FirebaseUser, onSignOut: () -> Unit) {
    val uid = user.uid
    val email = user.email.orEmpty()
    var owner by remember(uid) { mutableStateOf(false) }
    var permissions by remember(uid) { mutableStateOf(emptySet<String>()) }
    var ownUsername by remember(uid) { mutableStateOf(user.displayName.orEmpty()) }
    var activeChat by remember { mutableStateOf<ChatContact?>(null) }
    var showAdmin by remember { mutableStateOf(false) }
    var showAdd by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val contacts = remember { mutableStateListOf<ChatContact>() }

    LaunchedEffect(uid) {
        db.reference.child("users").child(uid).child("username").get()
            .addOnSuccessListener { ownUsername = it.getValue(String::class.java).orEmpty() }
        user.getIdTokenResult(true).addOnSuccessListener { token ->
            owner = token.claims["owner"] == true
            @Suppress("UNCHECKED_CAST")
            val claims = token.claims["adminPermissions"] as? Map<String, Any?>
            permissions = PermissionLabels.keys.filterTo(mutableSetOf()) { claims?.get(it) == true }
        }
    }
    DisposableEffect(uid) {
        val ref = db.reference.child("user_chats").child(uid)
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val result = snapshot.children.mapNotNull { item ->
                    val peerUid = item.key ?: return@mapNotNull null
                    ChatContact(
                        peerUid,
                        item.child("email").getValue(String::class.java).orEmpty(),
                        item.child("username").getValue(String::class.java).orEmpty(),
                        item.child("lastMessage").getValue(String::class.java) ?: "Start a conversation",
                        item.child("chatId").getValue(String::class.java) ?: buildChatId(uid, peerUid)
                    )
                }
                contacts.clear()
                contacts.addAll(result)
            }
            override fun onCancelled(error: DatabaseError) {}
        }
        ref.addValueEventListener(listener)
        onDispose { ref.removeEventListener(listener) }
    }

    if (showAdmin && (owner || permissions.isNotEmpty())) {
        BackHandler { showAdmin = false }
        AdminScreen(db, owner, permissions) { showAdmin = false }
        return
    }
    activeChat?.let { contact ->
        BackHandler { activeChat = null }
        DirectChatScreen(db, uid, email, contact, owner || "chat_moderation" in permissions) { activeChat = null }
        return
    }
    val filtered = contacts.filter {
        val text = "${it.username} ${it.email} ${it.lastMessage}"
        query.isBlank() || text.contains(query, ignoreCase = true)
    }

    Column(Modifier.fillMaxSize().background(Background)) {
        Row(
            Modifier.fillMaxWidth().background(Surface).padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("CRUSIRE", color = Accent, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text(email, color = Color(0xFF9CA3AF), fontSize = 11.sp, maxLines = 1)
            }
            if (owner || permissions.isNotEmpty()) {
                TextButton(onClick = { showAdmin = true }) { Text("Admin", color = Color(0xFFF87171)) }
            }
            TextButton(onClick = { showAdd = true }) { Text("+ Add", color = Color(0xFFA78BFA)) }
            TextButton(onClick = onSignOut) { Text("Sign out", color = Color(0xFF9CA3AF)) }
        }
        OutlinedTextField(
            query, { query = it }, placeholder = { Text("Search chats") }, singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)
        )
        if (filtered.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(if (contacts.isEmpty()) "No conversations yet" else "No matching chats", color = Color.White, fontSize = 17.sp)
                    Spacer(Modifier.height(8.dp))
                    Text("Search for a CRUSIRE user to start a private chat.", color = Color(0xFF9CA3AF))
                    TextButton(onClick = { showAdd = true }) { Text("Find people", color = Accent) }
                }
            }
        } else {
            LazyColumn(Modifier.fillMaxSize().padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(filtered, key = { it.uid }) { contact ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Surface),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().clickable { activeChat = contact }
                    ) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(42.dp).clip(CircleShape).background(Accent), contentAlignment = Alignment.Center) {
                                Text(contact.username.firstOrNull()?.uppercase() ?: "?", color = Color.White, fontWeight = FontWeight.Bold)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(contact.username.ifBlank { contact.email }, color = Color.White, fontWeight = FontWeight.SemiBold)
                                Text(contact.lastMessage, color = Color(0xFF9CA3AF), fontSize = 12.sp, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }
    if (showAdd) {
        AddPersonDialog(db, uid, email, ownUsername, { showAdd = false }) {
            showAdd = false
            activeChat = it
        }
    }
}

@Composable
private fun AddPersonDialog(
    db: FirebaseDatabase,
    uid: String,
    email: String,
    username: String,
    onDismiss: () -> Unit,
    onSelected: (ChatContact) -> Unit
) {
    var query by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("Search by username or email.") }
    var loading by remember { mutableStateOf(false) }
    val results = remember { mutableStateListOf<UserProfile>() }

    fun search(raw: String) {
        val term = raw.trim().lowercase(Locale.ROOT)
        if (term.isEmpty()) {
            results.clear()
            status = "Search by username or email."
            return
        }
        loading = true
        val searchField = if (term.contains("@")) "searchEmail" else "searchUsername"
        db.reference.child("users").orderByChild(searchField).startAt(term).endAt("$term\uf8ff").limitToFirst(20).get()
            .addOnSuccessListener { snapshot ->
                val found = snapshot.children.mapNotNull { item ->
                    val otherUid = item.key ?: return@mapNotNull null
                    if (otherUid == uid) return@mapNotNull null
                    UserProfile(
                        otherUid,
                        item.child("username").getValue(String::class.java).orEmpty(),
                        item.child("email").getValue(String::class.java).orEmpty()
                    )
                }
                results.clear()
                results.addAll(found)
                loading = false
                status = if (found.isEmpty()) "No matching users." else ""
            }
            .addOnFailureListener { loading = false; status = it.localizedMessage ?: "Search failed." }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Surface,
        title = { Text("Find people", color = Color.White, fontWeight = FontWeight.Bold) },
        text = {
            Column {
                OutlinedTextField(query, { query = it; search(it) }, placeholder = { Text("Username or email") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (loading || status.isNotBlank()) Text(if (loading) "Searching…" else status, color = Color(0xFF9CA3AF), modifier = Modifier.padding(vertical = 8.dp))
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 220.dp)) {
                    items(results, key = { it.uid }) { profile ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("@${profile.username}", color = Color.White)
                                Text(profile.email, color = Color(0xFF9CA3AF), fontSize = 12.sp)
                            }
                            TextButton(onClick = {
                                val chatId = buildChatId(uid, profile.uid)
                                val root = db.reference.child("direct_messages").child(chatId)
                                root.child("participants").child(uid).setValue(true)
                                    .addOnSuccessListener {
                                        root.child("participants").child(profile.uid).setValue(true)
                                            .addOnSuccessListener {
                                                val updates = mapOf(
                                                    "user_chats/$uid/${profile.uid}" to mapOf(
                                                        "email" to profile.email, "username" to profile.username,
                                                        "lastMessage" to "Connected on CRUSIRE", "chatId" to chatId
                                                    ),
                                                    "user_chats/${profile.uid}/$uid" to mapOf(
                                                        "email" to email, "username" to username,
                                                        "lastMessage" to "Connected on CRUSIRE", "chatId" to chatId
                                                    )
                                                )
                                                db.reference.updateChildren(updates)
                                                    .addOnSuccessListener { onSelected(ChatContact(profile.uid, profile.email, profile.username, "Connected on CRUSIRE", chatId)) }
                                                    .addOnFailureListener { status = it.localizedMessage ?: "Could not create chat." }
                                            }
                                            .addOnFailureListener { status = it.localizedMessage ?: "Could not create chat." }
                                    }
                                    .addOnFailureListener { status = it.localizedMessage ?: "Could not create chat." }
                            }) { Text("Chat", color = Accent) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close", color = Accent) } }
    )
}

@Composable
private fun DirectChatScreen(
    db: FirebaseDatabase,
    uid: String,
    email: String,
    contact: ChatContact,
    canModerate: Boolean,
    onBack: () -> Unit
) {
    var draft by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<DirectMessage?>(null) }
    var editText by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf("") }
    val messages = remember(contact.chatId) { mutableStateListOf<DirectMessage>() }
    var membershipReady by remember(contact.chatId) { mutableStateOf(false) }
    LaunchedEffect(contact.chatId, uid, contact.uid) {
        val participants = db.reference.child("direct_messages").child(contact.chatId).child("participants")
        participants.child(uid).setValue(true).addOnSuccessListener {
            participants.child(contact.uid).setValue(true)
                .addOnSuccessListener { membershipReady = true }
                .addOnFailureListener { notice = it.localizedMessage ?: "Could not open this chat." }
        }.addOnFailureListener { notice = it.localizedMessage ?: "Could not open this chat." }
    }
    DisposableEffect(contact.chatId, membershipReady) {
        if (!membershipReady) return@DisposableEffect onDispose {}
        val ref = db.reference.child("direct_messages").child(contact.chatId)
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                fun parse(item: DataSnapshot, legacy: Boolean): DirectMessage? {
                    val id = item.key ?: return null
                    val text = item.child("text").getValue(String::class.java).orEmpty()
                    if (text.isBlank()) return null
                    return DirectMessage(
                        id,
                        item.child("senderUid").getValue(String::class.java).orEmpty(),
                        item.child("senderEmail").getValue(String::class.java).orEmpty(),
                        text,
                        item.child("timestamp").getValue(Long::class.java) ?: 0L,
                        item.child("editedAt").getValue(Long::class.java),
                        legacy
                    )
                }
                val rows = snapshot.child("messages").children.mapNotNull { parse(it, false) } +
                    snapshot.children.filter { it.key != "messages" && it.key != "participants" }
                        .mapNotNull { parse(it, true) }
                messages.clear()
                messages.addAll(rows.sortedBy { it.timestamp })
            }
            override fun onCancelled(error: DatabaseError) { notice = error.message }
        }
        ref.addValueEventListener(listener)
        onDispose { ref.removeEventListener(listener) }
    }

    Column(Modifier.fillMaxSize().background(Background)) {
        Row(Modifier.fillMaxWidth().background(Surface).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("← Back", color = Accent) }
            Column {
                Text("@${contact.username.ifBlank { contact.email }}", color = Color.White, fontWeight = FontWeight.SemiBold)
                Text("CRUSIRE private chat", color = Color(0xFF9CA3AF), fontSize = 11.sp)
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(messages, key = { it.id }) { message ->
                val mine = message.senderUid == uid
                Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
                    Card(colors = CardDefaults.cardColors(containerColor = if (mine) Accent else Surface), shape = RoundedCornerShape(14.dp)) {
                        Column(Modifier.widthIn(max = 300.dp).padding(11.dp)) {
                            Text(if (mine) "You" else message.senderEmail, color = Color.White.copy(alpha = 0.75f), fontSize = 10.sp)
                            Text(message.text, color = Color.White, fontSize = 15.sp)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(formatTime(message.timestamp) + if (message.editedAt != null) " · edited" else "", color = Color.White.copy(alpha = 0.7f), fontSize = 10.sp)
                                if (mine || canModerate) {
                                    Spacer(Modifier.width(8.dp))
                                    if (mine && !message.legacy) Text("Edit", color = Color.White, fontSize = 10.sp, modifier = Modifier.clickable { editing = message; editText = message.text })
                                    Spacer(Modifier.width(8.dp))
                                    if (!message.legacy) {
                                        Text("Delete", color = Color.White, fontSize = 10.sp, modifier = Modifier.clickable {
                                            db.reference.child("direct_messages").child(contact.chatId).child("messages").child(message.id).removeValue()
                                                .addOnFailureListener { notice = it.localizedMessage ?: "Delete failed." }
                                        })
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (notice.isNotBlank()) Text(notice, color = Color(0xFFF87171), modifier = Modifier.padding(horizontal = 12.dp))
        Row(Modifier.fillMaxWidth().background(Surface).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(draft, { draft = it.take(4000) }, placeholder = { Text("Message") }, modifier = Modifier.weight(1f), maxLines = 4)
            Spacer(Modifier.width(8.dp))
            Button(enabled = draft.isNotBlank(), onClick = {
                val clean = draft.trim()
                val ref = db.reference.child("direct_messages").child(contact.chatId).child("messages").push()
                ref.setValue(
                    mapOf("senderUid" to uid, "senderEmail" to email, "text" to clean, "timestamp" to ServerValue.TIMESTAMP)
                ).addOnSuccessListener {
                    draft = ""
                    val updates = mapOf(
                        "user_chats/$uid/${contact.uid}/lastMessage" to clean,
                        "user_chats/$uid/${contact.uid}/lastMessageTimestamp" to ServerValue.TIMESTAMP,
                        "user_chats/${contact.uid}/$uid/lastMessage" to clean,
                        "user_chats/${contact.uid}/$uid/lastMessageTimestamp" to ServerValue.TIMESTAMP
                    )
                    db.reference.updateChildren(updates).addOnFailureListener { notice = it.localizedMessage ?: "Could not update chat preview." }
                }.addOnFailureListener { notice = it.localizedMessage ?: "Message could not be sent." }
            }) { Text("Send") }
        }
    }

    editing?.let { message ->
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("Edit message") },
            text = { OutlinedTextField(editText, { editText = it.take(4000) }, modifier = Modifier.fillMaxWidth()) },
            confirmButton = {
                TextButton(onClick = {
                    val clean = editText.trim()
                    if (clean.isNotBlank()) {
                        db.reference.child("direct_messages").child(contact.chatId).child("messages").child(message.id)
                            .updateChildren(mapOf("text" to clean, "editedAt" to ServerValue.TIMESTAMP))
                            .addOnFailureListener { notice = it.localizedMessage ?: "Edit failed." }
                    }
                    editing = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun AdminScreen(db: FirebaseDatabase, owner: Boolean, permissions: Set<String>, onBack: () -> Unit) {
    val users = remember { mutableStateListOf<UserProfile>() }
    val violations = remember { mutableStateListOf<RuleViolation>() }
    val canSeeUsers = owner || "user_management" in permissions || "analytics" in permissions
    val canSeeReports = owner || "reports" in permissions || "chat_moderation" in permissions
    DisposableEffect(canSeeUsers, canSeeReports) {
        val listeners = mutableListOf<Pair<com.google.firebase.database.Query, ValueEventListener>>()
        if (canSeeUsers) {
            val query = db.reference.child("users").limitToLast(100)
            val listener = object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    users.clear()
                    users.addAll(snapshot.children.mapNotNull { item ->
                        val id = item.key ?: return@mapNotNull null
                        UserProfile(id, item.child("username").getValue(String::class.java).orEmpty(), item.child("email").getValue(String::class.java).orEmpty())
                    })
                }
                override fun onCancelled(error: DatabaseError) {}
            }
            query.addValueEventListener(listener)
            listeners += query to listener
        }
        if (canSeeReports) {
            val query = db.reference.child("rule_violations").limitToLast(100)
            val listener = object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    violations.clear()
                    violations.addAll(snapshot.children.mapNotNull { item ->
                        val id = item.key ?: return@mapNotNull null
                        RuleViolation(
                            id,
                            item.child("actorEmail").getValue(String::class.java).orEmpty(),
                            item.child("reason").getValue(String::class.java).orEmpty(),
                            item.child("detail").getValue(String::class.java).orEmpty(),
                            item.child("timestamp").getValue(Long::class.java) ?: 0L
                        )
                    }.reversed())
                }
                override fun onCancelled(error: DatabaseError) {}
            }
            query.addValueEventListener(listener)
            listeners += query to listener
        }
        onDispose { listeners.forEach { (query, listener) -> query.removeEventListener(listener) } }
    }

    Column(Modifier.fillMaxSize().background(Background)) {
        Row(Modifier.fillMaxWidth().background(Surface).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("← Back", color = Accent) }
            Text(if (owner) "Owner console" else "Admin console", color = Color.White, fontWeight = FontWeight.Bold)
        }
        LazyColumn(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            item { Text("Permission categories", color = Accent, fontWeight = FontWeight.Bold) }
            items(PermissionLabels.toList()) { (key, label) ->
                val granted = owner || key in permissions
                Text(
                    "$label  ${if (granted) "Enabled" else "Not assigned"}",
                    color = if (granted) Color.White else Color(0xFF9CA3AF),
                    modifier = Modifier.fillMaxWidth().background(Surface, RoundedCornerShape(10.dp)).padding(12.dp)
                )
            }
            if (canSeeReports) {
                item { Text("Reports (${violations.size})", color = Color(0xFFF87171), fontWeight = FontWeight.Bold) }
                items(violations, key = { it.id }) { item ->
                    Text("${item.reason}\n${item.actorEmail} · ${item.detail}", color = Color.White, modifier = Modifier.fillMaxWidth().background(Surface, RoundedCornerShape(10.dp)).padding(12.dp))
                }
            }
            if (canSeeUsers) {
                item { Text("Users (${users.size})", color = Accent, fontWeight = FontWeight.Bold) }
                items(users, key = { it.uid }) { item ->
                    Text("@${item.username} · ${item.email}", color = Color.White, modifier = Modifier.fillMaxWidth().background(Surface, RoundedCornerShape(10.dp)).padding(12.dp))
                }
            }
        }
    }
}

private fun formatTime(timestamp: Long): String =
    if (timestamp <= 0L) "" else SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(timestamp))

private fun buildChatId(first: String, second: String): String =
    listOf(first, second).sorted().joinToString("_")

private data class ChatContact(val uid: String, val email: String, val username: String, val lastMessage: String, val chatId: String)
private data class UserProfile(val uid: String, val username: String, val email: String)
private data class DirectMessage(val id: String, val senderUid: String, val senderEmail: String, val text: String, val timestamp: Long, val editedAt: Long?, val legacy: Boolean)
private data class RuleViolation(val id: String, val actorEmail: String, val reason: String, val detail: String, val timestamp: Long)
