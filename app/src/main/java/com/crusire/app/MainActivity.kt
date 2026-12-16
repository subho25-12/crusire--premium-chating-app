package com.crusire.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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

private const val DB_URL =
    "https://causeire-943c5-default-rtdb.asia-southeast1.firebasedatabase.app"

data class UserProfile(
    val uid: String = "",
    val email: String = "",
    val role: String = "user"
)

data class ChatContact(
    val uid: String = "",
    val email: String = "",
    val lastMessage: String = ""
)

data class DirectMessage(
    val id: String = "",
    val senderUid: String = "",
    val senderEmail: String = "",
    val text: String = "",
    val timestamp: Long = 0L
)

fun buildChatId(uid1: String, uid2: String): String {
    return listOf(uid1, uid2).sorted().joinToString("_")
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
        } catch (t: Throwable) {
            "${t::class.java.simpleName}: ${t.message}"
        }

        setContent {
            val darkScheme = darkColorScheme(
                primary = Color(0xFF8B5CF6),
                background = Color(0xFF0B0D12),
                surface = Color(0xFF151922)
            )
            MaterialTheme(colorScheme = darkScheme) {
                if (initError != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0xFF0B0D12))
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(text = initError, color = Color(0xFFF87171))
                    }
                    return@MaterialTheme
                }

                val auth = remember { FirebaseAuth.getInstance() }
                val db = remember { FirebaseDatabase.getInstance(DB_URL) }
                var currentUser by remember { mutableStateOf(auth.currentUser) }

                if (currentUser == null) {
                    AuthScreen(
                        auth = auth,
                        db = db,
                        onAuthSuccess = { currentUser = auth.currentUser }
                    )
                } else {
                    CrusireHomeApp(
                        db = db,
                        currentUid = currentUser?.uid ?: "",
                        currentEmail = currentUser?.email ?: "user",
                        onSignOut = {
                            auth.signOut()
                            currentUser = null
                        }
                    )
                }
            }
        }
    }
}

@Composable
fun AuthScreen(
    auth: FirebaseAuth,
    db: FirebaseDatabase,
    onAuthSuccess: () -> Unit
) {
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var statusText by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }

    fun syncUserRecord(uid: String, rawEmail: String) {
        val clean = rawEmail.trim()
        val userRef = db.reference.child("users").child(uid)
        userRef.child("uid").setValue(uid)
        userRef.child("email").setValue(clean)
        userRef.child("searchEmail").setValue(clean.lowercase())
        userRef.child("role").get().addOnSuccessListener { snap ->
            if (!snap.exists()) {
                userRef.child("role").setValue("user")
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0B0D12))
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "CRUSIRE",
            color = Color(0xFF8B5CF6),
            fontSize = 32.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Sign in or create your account",
            color = Color(0xFF9CA3AF),
            fontSize = 14.sp
        )
        Spacer(modifier = Modifier.height(24.dp))

        OutlinedTextField(
            value = email,
            onValueChange = { email = it },
            label = { Text("Email") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(12.dp))

        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("Password (6+ chars)") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(20.dp))

        Button(
            onClick = {
                if (email.isBlank() || password.length < 6) {
                    statusText = "Enter a valid email and 6+ character password."
                    return@Button
                }
                isLoading = true
                statusText = ""
                auth.signInWithEmailAndPassword(email.trim(), password)
                    .addOnSuccessListener { res ->
                        val uid = res.user?.uid
                        if (uid != null) syncUserRecord(uid, email)
                        isLoading = false
                        onAuthSuccess()
                    }
                    .addOnFailureListener {
                        isLoading = false
                        statusText = it.localizedMessage ?: "Sign in failed"
                    }
            },
            enabled = !isLoading,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Sign In")
        }

        Spacer(modifier = Modifier.height(10.dp))

        OutlinedButton(
            onClick = {
                if (email.isBlank() || password.length < 6) {
                    statusText = "Enter a valid email and 6+ character password."
                    return@OutlinedButton
                }
                isLoading = true
                statusText = ""
                auth.createUserWithEmailAndPassword(email.trim(), password)
                    .addOnSuccessListener { res ->
                        val uid = res.user?.uid
                        if (uid != null) syncUserRecord(uid, email)
                        isLoading = false
                        onAuthSuccess()
                    }
                    .addOnFailureListener {
                        isLoading = false
                        statusText = it.localizedMessage ?: "Sign up failed"
                    }
            },
            enabled = !isLoading,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Create Account")
        }

        if (statusText.isNotEmpty()) {
            Spacer(modifier = Modifier.height(14.dp))
            Text(text = statusText, color = Color(0xFFF87171), fontSize = 13.sp)
        }
    }
}

@Composable
fun CrusireHomeApp(
    db: FirebaseDatabase,
    currentUid: String,
    currentEmail: String,
    onSignOut: () -> Unit
) {
    var myRole by remember { mutableStateOf("user") }
    var activeChat by remember { mutableStateOf<ChatContact?>(null) }
    var showAddDialog by remember { mutableStateOf(false) }
    var contactSearchQuery by remember { mutableStateOf("") }
    val contacts = remember { mutableStateListOf<ChatContact>() }

    LaunchedEffect(currentUid) {
        if (currentUid.isBlank()) return@LaunchedEffect
        val clean = currentEmail.trim()
        val userRef = db.reference.child("users").child(currentUid)
        userRef.child("uid").setValue(currentUid)
        userRef.child("email").setValue(clean)
        userRef.child("searchEmail").setValue(clean.lowercase())
    }

    DisposableEffect(currentUid) {
        if (currentUid.isBlank()) return@DisposableEffect onDispose {}

        val roleRef = db.reference.child("users").child(currentUid).child("role")
        val roleListener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                snapshot.getValue(String::class.java)?.let {
                    if (it.isNotBlank()) myRole = it
                }
            }
            override fun onCancelled(error: DatabaseError) {}
        }
        roleRef.addValueEventListener(roleListener)

        val chatsRef = db.reference.child("user_chats").child(currentUid)
        val chatsListener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val loaded = mutableListOf<ChatContact>()
                for (child in snapshot.children) {
                    val uid = child.key ?: continue
                    val email = child.child("email").getValue(String::class.java) ?: "Unknown"
                    val lastMsg = child.child("lastMessage").getValue(String::class.java)
                        ?: "Tap to start chatting"
                    loaded.add(ChatContact(uid = uid, email = email, lastMessage = lastMsg))
                }
                contacts.clear()
                contacts.addAll(loaded)
            }
            override fun onCancelled(error: DatabaseError) {}
        }
        chatsRef.addValueEventListener(chatsListener)

        onDispose {
            roleRef.removeEventListener(roleListener)
            chatsRef.removeEventListener(chatsListener)
        }
    }

    val openedContact = activeChat
    if (openedContact != null) {
        BackHandler { activeChat = null }
        DirectChatScreen(
            db = db,
            currentUid = currentUid,
            currentEmail = currentEmail,
            otherUser = openedContact,
            onBack = { activeChat = null }
        )
        return
    }

    val filteredContacts = remember(contacts.size, contactSearchQuery) {
        val q = contactSearchQuery.trim().lowercase()
        if (q.isEmpty()) contacts.toList()
        else contacts.filter {
            it.email.lowercase().contains(q) || it.lastMessage.lowercase().contains(q)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0B0D12))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF151922))
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "CRUSIRE",
                    color = Color(0xFF8B5CF6),
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "$currentEmail • $myRole",
                    color = Color(0xFF9CA3AF),
                    fontSize = 12.sp
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = { showAddDialog = true },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text("+ Add", fontSize = 13.sp)
                }
                Spacer(modifier = Modifier.width(6.dp))
                TextButton(onClick = onSignOut) {
                    Text("Sign out", color = Color(0xFFA78BFA), fontSize = 13.sp)
                }
            }
        }

        OutlinedTextField(
            value = contactSearchQuery,
            onValueChange = { contactSearchQuery = it },
            placeholder = { Text("Search people or chats...") },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp)
        )

        if (filteredContacts.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = if (contacts.isEmpty()) "No people added yet" else "No matching chats",
                    color = Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Tap + Add to find someone by email and start a private chat.",
                    color = Color(0xFF9CA3AF),
                    fontSize = 13.sp
                )
                Spacer(modifier = Modifier.height(16.dp))
                Button(onClick = { showAddDialog = true }) {
                    Text("+ Add People")
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(filteredContacts, key = { it.uid }) { contact ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF151922)),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { activeChat = contact }
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(42.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF8B5CF6)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = contact.email.firstOrNull()?.uppercase() ?: "?",
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 16.sp
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = contact.email,
                                    color = Color.White,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 15.sp
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = contact.lastMessage,
                                    color = Color(0xFF9CA3AF),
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

    if (showAddDialog) {
        AddPersonDialog(
            db = db,
            currentUid = currentUid,
            currentEmail = currentEmail,
            onDismiss = { showAddDialog = false },
            onPersonSelected = { contact ->
                showAddDialog = false
                activeChat = contact
            }
        )
    }
}

@Composable
fun AddPersonDialog(
    db: FirebaseDatabase,
    currentUid: String,
    currentEmail: String,
    onDismiss: () -> Unit,
    onPersonSelected: (ChatContact) -> Unit
) {
    var searchEmail by remember { mutableStateOf("") }
    var isSearching by remember { mutableStateOf(false) }
    var infoMessage by remember { mutableStateOf("Type an email to search registered CRUSIRE users.") }
    val results = remember { mutableStateListOf<UserProfile>() }

    fun runSearch(queryRaw: String) {
        val q = queryRaw.trim().lowercase()
        if (q.isEmpty()) {
            results.clear()
            infoMessage = "Type an email to search registered CRUSIRE users."
            return
        }
        isSearching = true
        db.reference.child("users")
            .orderByChild("searchEmail")
            .startAt(q)
            .endAt(q + "\uf8ff")
            .limitToFirst(20)
            .get()
            .addOnSuccessListen
