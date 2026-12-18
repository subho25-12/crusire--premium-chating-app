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
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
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

data class ChatContact(val uid: String, val username: String, val lastMessage: String)
private data class DirectMessage(
    val id: String,
    val senderUid: String,
    val text: String,
    val timestamp: Long,
    val replyToId: String? = null,
    val replyText: String? = null,
    val edited: Boolean = false
)
private data class UserProfile(val uid: String, val username: String, val displayName: String, val role: String)
private data class RuleViolation(
    val id: String,
    val actorUid: String,
    val reason: String,
    val detail: String,
    val timestamp: Long
)

private fun buildChatId(first: String, second: String): String =
    listOf(first, second).sorted().joinToString("_")

private fun defaultUsername(uid: String) = "user_${uid.takeLast(6).lowercase()}"

private fun syncUser(db: FirebaseDatabase, uid: String) {
    val accountRef = db.reference.child("users").child(uid)
    accountRef.child("uid").setValue(uid)
    accountRef.child("role").get().addOnSuccessListener {
        if (!it.exists()) accountRef.child("role").setValue("user")
    }
    accountRef.child("email").removeValue()
    accountRef.child("searchEmail").removeValue()
    val profileRef = db.reference.child("public_profiles").child(uid)
    profileRef.child("username").get().addOnSuccessListener { snapshot ->
        val username = snapshot.getValue(String::class.java)?.takeIf(String::isNotBlank)
            ?: defaultUsername(uid)
        profileRef.child("username").setValue(username)
        profileRef.child("usernameLower").setValue(username.lowercase())
        profileRef.child("displayName").get().addOnSuccessListener {
            if (!it.exists()) profileRef.child("displayName").setValue(username)
        }
        db.reference.child("username_index").child(username.lowercase()).setValue(uid)
    }
}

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
                        CrusireHomeApp(db, currentUser?.uid ?: "") {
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
                .addOnSuccessListener { res -> res.user?.uid?.let { syncUser(db, it) }; isLoading = false; onAuthSuccess() }
                .addOnFailureListener { isLoading = false; statusText = it.localizedMessage ?: "Sign in failed" }
        }, enabled = !isLoading, modifier = Modifier.fillMaxWidth()) { Text("Sign In") }
        Spacer(Modifier.height(10.dp))
        OutlinedButton(onClick = {
            if (email.isBlank() || password.length < 6) { statusText = "Enter valid email and 6+ char password."; return@OutlinedButton }
            isLoading = true; statusText = ""
            auth.createUserWithEmailAndPassword(email.trim(), password)
                .addOnSuccessListener { res -> res.user?.uid?.let { syncUser(db, it) }; isLoading = false; onAuthSuccess() }
                .addOnFailureListener { isLoading = false; statusText = it.localizedMessage ?: "Sign up failed" }
        }, enabled = !isLoading, modifier = Modifier.fillMaxWidth()) { Text("Create Account") }
        if (statusText.isNotEmpty()) { Spacer(Modifier.height(14.dp)); Text(statusText, color = Color(0xFFF87171), fontSize = 13.sp) }
    }
}
@Composable
fun CrusireHomeApp(db: FirebaseDatabase, currentUid: String, onSignOut: () -> Unit) {
    var myRole by remember { mutableStateOf("user") }
    var activeChat by remember { mutableStateOf<ChatContact?>(null) }
    var showAdminScreen by remember { mutableStateOf(false) }
    var showProfileScreen by remember { mutableStateOf(false) }
    var showWorldChat by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var searchStatus by remember { mutableStateOf("") }
    val searchResults = remember { mutableStateListOf<UserProfile>() }
    val contacts = remember { mutableStateListOf<ChatContact>() }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()

    LaunchedEffect(currentUid) {
        if (currentUid.isBlank()) return@LaunchedEffect
        syncUser(db, currentUid)
    }

    LaunchedEffect(searchQuery, currentUid) {
        val query = searchQuery.trim().lowercase()
        searchResults.clear()
        if (query.length < 2) {
            searchStatus = ""
            return@LaunchedEffect
        }
        kotlinx.coroutines.delay(250)
        db.reference.child("public_profiles").orderByChild("usernameLower")
            .startAt(query).endAt(query + "\uf8ff").limitToFirst(20).get()
            .addOnSuccessListener { snapshot ->
                if (searchQuery.trim().lowercase() != query) return@addOnSuccessListener
                searchResults.clear()
                for (child in snapshot.children) {
                    val uid = child.key ?: continue
                    if (uid == currentUid) continue
                    val username = child.child("username").getValue(String::class.java) ?: continue
                    val displayName = child.child("displayName").getValue(String::class.java) ?: username
                    val role = child.child("role").getValue(String::class.java) ?: "user"
                    searchResults.add(UserProfile(uid, username, displayName, role))
                }
                searchStatus = if (searchResults.isEmpty()) "No usernames found." else ""
            }
            .addOnFailureListener { searchStatus = it.localizedMessage ?: "Search failed." }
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
                    val username = c.child("username").getValue(String::class.java) ?: "Unknown"
                    val last = c.child("lastMessage").getValue(String::class.java) ?: "Tap to chat"
                    list.add(ChatContact(uid, username, last))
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
        ProfileScreen(db, currentUid) { showProfileScreen = false }
        return
    }

    if (showWorldChat) {
        BackHandler { showWorldChat = false }
        WorldChatScreen(db, currentUid, contacts.map { it.uid }.toSet()) { showWorldChat = false }
        return
    }

    if (showSettings) {
        BackHandler { showSettings = false }
        ChatSettingsScreen { showSettings = false }
        return
    }

    val opened = activeChat
    if (opened != null) {
        BackHandler { activeChat = null }
        DirectChatScreen(db, currentUid, opened) { activeChat = null }
        return
    }

    val filtered = remember(contacts.size, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) contacts.toList()
        else contacts.filter { it.username.lowercase().contains(q) || it.lastMessage.lowercase().contains(q) }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(drawerContainerColor = Color(0xFF151922)) {
                Text("CRUSIRE", Modifier.padding(20.dp), color = Color(0xFFA78BFA), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                NavigationDrawerItem(label = { Text("World chat") }, selected = false, onClick = {
                    showWorldChat = true
                    scope.launch { drawerState.close() }
                }, modifier = Modifier.padding(horizontal = 10.dp))
                NavigationDrawerItem(label = { Text("Profile") }, selected = false, onClick = {
                    showProfileScreen = true
                    scope.launch { drawerState.close() }
                }, modifier = Modifier.padding(horizontal = 10.dp))
                NavigationDrawerItem(label = { Text("Chat settings") }, selected = false, onClick = {
                    showSettings = true
                    scope.launch { drawerState.close() }
                }, modifier = Modifier.padding(horizontal = 10.dp))
                if (myRole == "admin") {
                    NavigationDrawerItem(label = { Text("Admin") }, selected = false, onClick = {
                        showAdminScreen = true
                        scope.launch { drawerState.close() }
                    }, modifier = Modifier.padding(horizontal = 10.dp))
                }
                NavigationDrawerItem(label = { Text("Sign out") }, selected = false, onClick = onSignOut, modifier = Modifier.padding(horizontal = 10.dp))
            }
        }
    ) {
        Column(Modifier.fillMaxSize().background(Color(0xFF0B0D12))) {
            Row(Modifier.fillMaxWidth().background(Color(0xFF151922)).padding(horizontal = 12.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { scope.launch { drawerState.open() } }, contentPadding = PaddingValues(8.dp)) {
                    Text("☰", color = Color.White, fontSize = 22.sp)
                }
                Column(Modifier.weight(1f)) {
                    Text("CRUSIRE", color = Color(0xFF8B5CF6), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text("Private chats", color = Color(0xFF9CA3AF), fontSize = 11.sp)
                }
            }
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Search chats and usernames...") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)
            )
            LazyColumn(Modifier.fillMaxSize().padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (searchQuery.isNotBlank()) {
                    item { Text("People", color = Color(0xFFA78BFA), fontWeight = FontWeight.SemiBold) }
                    items(searchResults, key = { "person_${it.uid}" }) { user ->
                        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF151922)), modifier = Modifier.fillMaxWidth()) {
                            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(user.displayName, color = Color.White, fontWeight = FontWeight.SemiBold)
                                    Text("@${user.username}", color = Color(0xFF9CA3AF), fontSize = 12.sp)
                                }
                                TextButton(onClick = { sendMessageRequest(db, currentUid, user.uid) }) {
                                    Text("Request", color = Color(0xFFA78BFA))
                                }
                            }
                        }
                    }
                    if (searchStatus.isNotEmpty()) item { Text(searchStatus, color = Color(0xFF9CA3AF), fontSize = 13.sp) }
                    item { Spacer(Modifier.height(6.dp)); Text("Chats", color = Color(0xFFA78BFA), fontWeight = FontWeight.SemiBold) }
                }
                items(filtered, key = { "chat_${it.uid}" }) { contact ->
                    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF151922)), shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().clickable { activeChat = contact }) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(42.dp).clip(CircleShape).background(Color(0xFF8B5CF6)), contentAlignment = Alignment.Center) {
                                Text(contact.username.firstOrNull()?.uppercase() ?: "?", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text("@${contact.username}", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                                Text(contact.lastMessage, color = Color(0xFF9CA3AF), fontSize = 12.sp, maxLines = 1)
                            }
                        }
                    }
                }
                if (filtered.isEmpty() && searchResults.isEmpty() && searchQuery.isBlank()) {
                    item { Text("No private chats yet. Search for a username or open World chat.", Modifier.padding(24.dp), color = Color(0xFF9CA3AF)) }
                }
            }
        }
    }
}

@Composable
fun AdminScreen(db: FirebaseDatabase, onBack: () -> Unit) {
    val users = remember { mutableStateListOf<UserProfile>() }
    val roles = remember { mutableStateMapOf<String, String>() }
    val violations = remember { mutableStateListOf<RuleViolation>() }

    DisposableEffect(Unit) {
        val usersRef = db.reference.child("public_profiles").limitToLast(100)
        val usersListener = object : ValueEventListener {
            override fun onDataChange(s: DataSnapshot) {
                val list = mutableListOf<UserProfile>()
                for (c in s.children) {
                    val uid = c.key ?: continue
                    val username = c.child("username").getValue(String::class.java) ?: "Unknown"
                    val displayName = c.child("displayName").getValue(String::class.java) ?: username
                    val rl = roles[uid] ?: "user"
                    list.add(UserProfile(uid, username, displayName, rl))
                }
                users.clear(); users.addAll(list)
            }
            override fun onCancelled(e: DatabaseError) {}
        }
        usersRef.addValueEventListener(usersListener)

        val rolesRef = db.reference.child("users")
        val rolesListener = object : ValueEventListener {
            override fun onDataChange(s: DataSnapshot) {
                roles.clear()
                for (child in s.children) {
                    val uid = child.key ?: continue
                    roles[uid] = child.child("role").getValue(String::class.java) ?: "user"
                }
                for (index in users.indices) {
                    val user = users[index]
                    users[index] = user.copy(role = roles[user.uid] ?: "user")
                }
            }
            override fun onCancelled(e: DatabaseError) {}
        }
        rolesRef.addValueEventListener(rolesListener)

        val violRef = db.reference.child("rule_violations").limitToLast(100)
        val violListener = object : ValueEventListener {
            override fun onDataChange(s: DataSnapshot) {
                val list = mutableListOf<RuleViolation>()
                for (c in s.children) {
                    val id = c.key ?: continue
                    val actorUid = c.child("actorUid").getValue(String::class.java) ?: "Unknown"
                    val rsn = c.child("reason").getValue(String::class.java) ?: "Rule Violation"
                    val dtl = c.child("detail").getValue(String::class.java) ?: ""
                    val ts = c.child("timestamp").getValue(Long::class.java) ?: 0L
                    list.add(RuleViolation(id, actorUid, rsn, dtl, ts))
                }
                violations.clear(); violations.addAll(list.reversed())
            }
            override fun onCancelled(e: DatabaseError) {}
        }
        violRef.addValueEventListener(violListener)
        onDispose {
            usersRef.removeEventListener(usersListener)
            rolesRef.removeEventListener(rolesListener)
            violRef.removeEventListener(violListener)
        }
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
                            Text("User ID: ${v.actorUid}", color = Color.White, fontSize = 13.sp)
                            Text("Message: ${v.detail}", color = Color(0xFF9CA3AF), fontSize = 12.sp)
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(10.dp)); Text("All Users (${users.size})", color = Color(0xFFA78BFA), fontSize = 16.sp, fontWeight = FontWeight.Bold) }
            items(users, key = { it.uid }) { u ->
                Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF151922)), modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("@${u.username} (${u.displayName})", color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Text(u.role, color = Color(0xFFA78BFA), fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun sendMessageRequest(db: FirebaseDatabase, senderUid: String, recipientUid: String) {
    db.reference.child("public_profiles").child(senderUid).child("username").get()
        .addOnSuccessListener { snapshot ->
            val username = snapshot.getValue(String::class.java) ?: defaultUsername(senderUid)
            val request = mapOf(
                "senderUid" to senderUid,
                "senderUsername" to username,
                "recipientUid" to recipientUid,
                "status" to "pending",
                "timestamp" to System.currentTimeMillis()
            )
            db.reference.child("message_requests").child(recipientUid).child(senderUid).setValue(request)
            db.reference.child("message_requests_outgoing").child(senderUid).child(recipientUid).setValue(request)
        }
}

private fun acceptMessageRequest(db: FirebaseDatabase, recipientUid: String, senderUid: String, senderUsername: String, recipientUsername: String) {
    val updates = mapOf(
        "/message_requests/$recipientUid/$senderUid/status" to "accepted",
        "/message_requests_outgoing/$senderUid/$recipientUid/status" to "accepted",
        "/user_chats/$recipientUid/$senderUid" to mapOf("username" to senderUsername, "lastMessage" to "Connected on CRUSIRE"),
        "/user_chats/$senderUid/$recipientUid" to mapOf("username" to recipientUsername, "lastMessage" to "Connected on CRUSIRE")
    )
    db.reference.updateChildren(updates)
}

@Composable
private fun WorldChatScreen(db: FirebaseDatabase, currentUid: String, connectedUids: Set<String>, onBack: () -> Unit) {
    val users = remember { mutableStateListOf<UserProfile>() }
    val incomingRequests = remember { mutableStateListOf<Pair<String, String>>() }
    val outgoing = remember { mutableStateListOf<String>() }
    var status by remember { mutableStateOf("") }
    var myUsername by remember { mutableStateOf(defaultUsername(currentUid)) }

    DisposableEffect(currentUid) {
        val usersRef = db.reference.child("public_profiles")
        val requestsRef = db.reference.child("message_requests").child(currentUid)
        val outgoingRef = db.reference.child("message_requests_outgoing").child(currentUid)
        val userListener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                users.clear()
                users.addAll(snapshot.children.mapNotNull { child ->
                    val uid = child.key ?: return@mapNotNull null
                    if (uid == currentUid) return@mapNotNull null
                    val username = child.child("username").getValue(String::class.java) ?: return@mapNotNull null
                    UserProfile(uid, username, child.child("displayName").getValue(String::class.java) ?: username, child.child("role").getValue(String::class.java) ?: "user")
                })
            }
            override fun onCancelled(error: DatabaseError) { status = error.message }
        }
        val incomingListener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                incomingRequests.clear()
                incomingRequests.addAll(snapshot.children.mapNotNull { child ->
                    if (child.child("status").getValue(String::class.java) != "pending") return@mapNotNull null
                    val sender = child.child("senderUid").getValue(String::class.java) ?: child.key ?: return@mapNotNull null
                    val username = child.child("senderUsername").getValue(String::class.java) ?: sender
                    sender to username
                })
            }
            override fun onCancelled(error: DatabaseError) { status = error.message }
        }
        val outgoingListener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                outgoing.clear()
                outgoing.addAll(snapshot.children.mapNotNull { child ->
                    if (child.child("status").getValue(String::class.java) == "pending") child.key else null
                })
            }
            override fun onCancelled(error: DatabaseError) { status = error.message }
        }
        val profileRef = db.reference.child("public_profiles").child(currentUid).child("username")
        val profileListener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) { snapshot.getValue(String::class.java)?.let { myUsername = it } }
            override fun onCancelled(error: DatabaseError) { status = error.message }
        }
        usersRef.addValueEventListener(userListener)
        requestsRef.addValueEventListener(incomingListener)
        outgoingRef.addValueEventListener(outgoingListener)
        profileRef.addValueEventListener(profileListener)
        onDispose {
            usersRef.removeEventListener(userListener)
            requestsRef.removeEventListener(incomingListener)
            outgoingRef.removeEventListener(outgoingListener)
            profileRef.removeEventListener(profileListener)
        }
    }

    Column(Modifier.fillMaxSize().background(Color(0xFF0B0D12))) {
        Row(Modifier.fillMaxWidth().background(Color(0xFF151922)).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("← Back", color = Color(0xFFA78BFA)) }
            Text("World chat", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
        LazyColumn(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Text("Message requests", color = Color(0xFFA78BFA), fontWeight = FontWeight.Bold) }
            if (incomingRequests.isEmpty()) item { Text("No pending requests.", color = Color(0xFF9CA3AF), fontSize = 13.sp) }
            items(incomingRequests, key = { "request_${it.first}" }) { (senderUid, senderUsername) ->
                Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF151922))) {
                    Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("@$senderUsername", Modifier.weight(1f), color = Color.White)
                        TextButton(onClick = {
                            acceptMessageRequest(db, currentUid, senderUid, senderUsername, myUsername)
                        }) { Text("Accept") }
                        TextButton(onClick = {
                            db.reference.child("message_requests").child(currentUid).child(senderUid).child("status").setValue("declined")
                            db.reference.child("message_requests_outgoing").child(senderUid).child(currentUid).child("status").setValue("declined")
                        }) { Text("Decline", color = Color(0xFFF87171)) }
                    }
                }
            }
            item { Spacer(Modifier.height(8.dp)); Text("Everyone", color = Color(0xFFA78BFA), fontWeight = FontWeight.Bold) }
            items(users, key = { "world_${it.uid}" }) { user ->
                Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF151922))) {
                    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(user.displayName, color = Color.White, fontWeight = FontWeight.SemiBold)
                            Text("@${user.username}", color = Color(0xFF9CA3AF), fontSize = 12.sp)
                        }
                        when {
                            user.uid in connectedUids -> Text("Connected", color = Color(0xFF9CA3AF), fontSize = 12.sp)
                            user.uid in outgoing -> Text("Pending", color = Color(0xFF9CA3AF), fontSize = 12.sp)
                            else -> TextButton(onClick = {
                                sendMessageRequest(db, currentUid, user.uid)
                                status = "Request sent to @${user.username}."
                            }) { Text("Request", color = Color(0xFFA78BFA)) }
                        }
                    }
                }
            }
            if (status.isNotEmpty()) item { Text(status, color = Color(0xFFA78BFA), fontSize = 13.sp) }
        }
    }
}

@Composable
private fun ChatSettingsScreen(onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().background(Color(0xFF0B0D12)).padding(20.dp)) {
        TextButton(onClick = onBack) { Text("← Back", color = Color(0xFFA78BFA)) }
        Text("Chat settings", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        Text("Private chats are available after a message request is accepted.", color = Color(0xFF9CA3AF))
    }
}

@Composable
fun DirectChatScreen(db: FirebaseDatabase, currentUid: String, otherUser: ChatContact, onBack: () -> Unit) {
    val chatId = remember(currentUid, otherUser.uid) { buildChatId(currentUid, otherUser.uid) }
    var draft by remember { mutableStateOf("") }
    var showSearch by remember { mutableStateOf(false) }
    var msgQuery by remember { mutableStateOf("") }
    var replyTo by remember { mutableStateOf<DirectMessage?>(null) }
    var editingMessageId by remember { mutableStateOf<String?>(null) }
    var selectedMessage by remember { mutableStateOf<DirectMessage?>(null) }
    val messages = remember { mutableStateListOf<DirectMessage>() }
    val listState = rememberLazyListState()

    DisposableEffect(chatId) {
        val ref = db.reference.child("direct_messages").child(chatId).limitToLast(100)
        val listener = object : ValueEventListener {
            override fun onDataChange(s: DataSnapshot) {
                val list = mutableListOf<DirectMessage>()
                for (c in s.children) {
                    val id = c.key ?: continue
                    val sUid = c.child("senderUid").getValue(String::class.java) ?: ""
                    val tx = c.child("text").getValue(String::class.java) ?: ""
                    val ts = c.child("timestamp").getValue(Long::class.java) ?: 0L
                    val replyId = c.child("replyToId").getValue(String::class.java)
                    val replyText = c.child("replyText").getValue(String::class.java)
                    val edited = c.child("edited").getValue(Boolean::class.java) ?: false
                    if (tx.isNotBlank()) list.add(DirectMessage(id, sUid, tx, ts, replyId, replyText, edited))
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

    LaunchedEffect(visible.lastOrNull()?.id, visible.size) {
        if (visible.isNotEmpty()) listState.animateScrollToItem(visible.lastIndex)
    }

    Column(Modifier.fillMaxSize().background(Color(0xFF0B0D12))) {
        Row(Modifier.fillMaxWidth().background(Color(0xFF151922)).padding(horizontal = 12.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                TextButton(onClick = onBack) { Text("<- Back", color = Color(0xFF8B5CF6), fontWeight = FontWeight.Bold) }
                Text("@${otherUser.username}", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
            TextButton(onClick = { showSearch = !showSearch; if (!showSearch) msgQuery = "" }) {
                Text(if (showSearch) "Done" else "Search", color = Color(0xFFA78BFA), fontSize = 13.sp)
            }
        }
        if (showSearch) {
            OutlinedTextField(value = msgQuery, onValueChange = { msgQuery = it }, placeholder = { Text("Search in chat") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp))
        }
        LazyColumn(state = listState, modifier = Modifier.weight(1f).fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(visible, key = { it.id }) { msg ->
                val mine = msg.senderUid == currentUid
                Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = if (mine) Color(0xFF8B5CF6) else Color(0xFF151922)),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .widthIn(max = 320.dp)
                            .combinedClickable(onClick = {}, onLongClick = { if (mine) selectedMessage = msg })
                            .pointerInput(msg.id) {
                                var horizontalTravel = 0f
                                detectHorizontalDragGestures(
                                    onHorizontalDrag = { _, delta -> horizontalTravel += delta },
                                    onDragEnd = {
                                        if (horizontalTravel > 48f) replyTo = msg
                                        horizontalTravel = 0f
                                    },
                                    onDragCancel = { horizontalTravel = 0f }
                                )
                            }
                    ) {
                        Column(Modifier.padding(12.dp)) {
                            if (!msg.replyText.isNullOrBlank()) {
                                Text("↪ ${msg.replyText}", color = Color(0xFFE9D5FF), fontSize = 12.sp, maxLines = 2)
                                Spacer(Modifier.height(4.dp))
                            }
                            Text(msg.text, color = Color.White, fontSize = 15.sp)
                            Spacer(Modifier.height(4.dp))
                            Text(
                                (if (msg.edited) "edited · " else "") +
                                    java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date(msg.timestamp)),
                                color = Color(0xFFD1D5DB),
                                fontSize = 10.sp
                            )
                        }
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
            Column(Modifier.weight(1f)) {
                replyTo?.let { replied ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Replying: ${replied.text}", Modifier.weight(1f), color = Color(0xFFA78BFA), maxLines = 1)
                        TextButton(onClick = { replyTo = null }) { Text("×") }
                    }
                }
                if (editingMessageId != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Editing message", Modifier.weight(1f), color = Color(0xFFA78BFA), fontSize = 12.sp)
                        TextButton(onClick = { editingMessageId = null; draft = "" }) { Text("Cancel") }
                    }
                }
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    placeholder = { Text("Message") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Spacer(Modifier.width(8.dp))
            Button(onClick = {
                val clean = draft.trim()
                if (clean.isNotEmpty() && currentUid.isNotBlank() && otherUser.uid.isNotBlank()) {
                    val editingId = editingMessageId
                    if (editingId != null) {
                        db.reference.child("direct_messages").child(chatId).child(editingId)
                            .updateChildren(mapOf("text" to clean, "edited" to true))
                        editingMessageId = null
                    } else {
                        val matchedWord = BANNED_WORDS.firstOrNull { clean.lowercase().contains(it) }
                        if (matchedWord != null) {
                            db.reference.child("rule_violations").push().setValue(
                                mapOf(
                                    "actorUid" to currentUid,
                                    "reason" to "Used banned word: $matchedWord",
                                    "detail" to clean,
                                    "timestamp" to System.currentTimeMillis()
                                )
                            )
                        }
                        val values = mutableMapOf<String, Any>(
                            "senderUid" to currentUid,
                            "text" to clean,
                            "timestamp" to System.currentTimeMillis()
                        )
                        replyTo?.let { values["replyToId"] = it.id; values["replyText"] = it.text }
                        db.reference.child("direct_messages").child(chatId).push().setValue(values)
                        replyTo = null
                        db.reference.child("user_chats").child(currentUid).child(otherUser.uid).child("lastMessage").setValue(clean)
                        db.reference.child("user_chats").child(otherUser.uid).child(currentUid).child("lastMessage").setValue(clean)
                    }
                    draft = ""
                }
            }) {
                Text(if (editingMessageId != null) "Save" else "Send")
            }
        }
    }

    selectedMessage?.let { selected ->
        AlertDialog(
            onDismissRequest = { selectedMessage = null },
            containerColor = Color(0xFF151922),
            title = { Text("Message options", color = Color.White) },
            text = { Text("Edit or delete this message.", color = Color(0xFF9CA3AF)) },
            confirmButton = {
                TextButton(onClick = {
                    draft = selected.text
                    editingMessageId = selected.id
                    replyTo = null
                    selectedMessage = null
                }) { Text("Edit") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        db.reference.child("direct_messages").child(chatId).child(selected.id).removeValue()
                        selectedMessage = null
                    }) { Text("Delete", color = Color(0xFFF87171)) }
                    TextButton(onClick = { selectedMessage = null }) { Text("Cancel") }
                }
            }
        )
    }
}

@Composable
private fun ProfileScreen(
    db: FirebaseDatabase,
    currentUid: String,
    onBack: () -> Unit
) {
    var displayName by remember(currentUid) {
        mutableStateOf(defaultUsername(currentUid))
    }
    var username by remember(currentUid) { mutableStateOf(defaultUsername(currentUid)) }
    var photoBase64 by remember(currentUid) { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var processingPhoto by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf("") }
    var feedbackIsError by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val userRef = remember(db, currentUid) { db.reference.child("public_profiles").child(currentUid) }

    DisposableEffect(userRef) {
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                snapshot.child("username").getValue(String::class.java)
                    ?.takeIf { it.isNotBlank() }
                    ?.let { username = it }
                snapshot.child("displayName").getValue(String::class.java)
                    ?.takeIf { it.isNotBlank() }
                    ?.let { displayName = it } ?: run { displayName = username }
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
            value = username,
            onValueChange = {
                username = it.lowercase()
                feedback = ""
            },
            label = { Text("Username") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(12.dp))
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
                val trimmedUsername = username.trim().lowercase()
                if (trimmedName.isEmpty()) {
                    feedback = "Display name cannot be empty."
                    feedbackIsError = true
                    return@Button
                }
                if (!trimmedUsername.matches(Regex("[a-z0-9_]{3,24}"))) {
                    feedback = "Username must be 3-24 characters (letters, numbers, underscores)."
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
                val indexRef = db.reference.child("username_index").child(trimmedUsername)
                indexRef.runTransaction(object : com.google.firebase.database.Transaction.Handler {
                    override fun doTransaction(currentData: com.google.firebase.database.MutableData): com.google.firebase.database.Transaction.Result {
                        val existingUid = currentData.getValue(String::class.java)
                        return if (existingUid == null || existingUid == currentUid) {
                            currentData.value = currentUid
                            com.google.firebase.database.Transaction.success(currentData)
                        } else {
                            com.google.firebase.database.Transaction.abort()
                        }
                    }

                    override fun onComplete(
                        error: DatabaseError?,
                        committed: Boolean,
                        currentData: DataSnapshot?
                    ) {
                        if (error != null || !committed) {
                            feedback = error?.message ?: "That username is already taken."
                            feedbackIsError = true
                            saving = false
                            return
                        }
                        val oldUsername = userRef.child("username")
                        oldUsername.get().addOnSuccessListener { oldValue ->
                            val old = oldValue.getValue(String::class.java)?.lowercase()
                            userRef.updateChildren(
                                mapOf(
                                    "username" to trimmedUsername,
                                    "usernameLower" to trimmedUsername,
                                    "displayName" to trimmedName,
                                    "photoBase64" to photoBase64
                                )
                            ).addOnSuccessListener {
                                if (old != null && old != trimmedUsername) {
                                    db.reference.child("username_index").child(old).removeValue()
                                }
                                username = trimmedUsername
                                displayName = trimmedName
                                feedback = "Profile saved."
                                feedbackIsError = false
                                saving = false
                            }.addOnFailureListener { saveError ->
                                feedback = saveError.localizedMessage ?: "Unable to save profile."
                                feedbackIsError = true
                                saving = false
                                if (old != trimmedUsername) indexRef.removeValue()
                            }
                        }.addOnFailureListener { readError ->
                            feedback = readError.localizedMessage ?: "Unable to read the current username."
                            feedbackIsError = true
                            saving = false
                            indexRef.removeValue()
                        }
                    }
                })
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
