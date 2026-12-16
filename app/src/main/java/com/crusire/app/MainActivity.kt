package com.crusire.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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

data class ChatMessage(
    val id: String = "",
    val senderEmail: String = "",
    val role: String = "MEMBER",
    val text: String = ""
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val initError: String? = try {
            if (FirebaseApp.getApps(this).isEmpty()) {
                val options = FirebaseOptions.fromResource(this) ?: FirebaseOptions.Builder()
                    .setProjectId("causeire-943c5")
                    .setApplicationId("1:700387414919:android:21f284052de4d27f67b922")
                    .setApiKey("AIzaSyDXm7Uibbkyr9JnNntqJ1NYtOwM7vtAxiI")
                    .setDatabaseUrl("https://causeire-943c5-default-rtdb.asia-southeast1.firebasedatabase.app")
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
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background)
                            .padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("CRUSIRE Init Error", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(initError, color = Color(0xFFF87171), fontSize = 14.sp)
                    }
                    return@MaterialTheme
                }

                val auth = remember { FirebaseAuth.getInstance() }
                val db = remember {
                    FirebaseDatabase.getInstance(
                        "https://causeire-943c5-default-rtdb.asia-southeast1.firebasedatabase.app"
                    )
                }
                var currentUser by remember { mutableStateOf(auth.currentUser) }

                if (currentUser == null) {
                    AuthScreen(
                        auth = auth,
                        db = db,
                        onAuthSuccess = { currentUser = auth.currentUser }
                    )
                } else {
                    ChatScreen(
                        db = db,
                        userEmail = currentUser?.email ?: "member",
                        userUid = currentUser?.uid ?: "",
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "CRUSIRE",
            color = Color.White,
            fontSize = 30.sp,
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
                        val uid = res.user?.uid ?: return@addOnSuccessListener
                        db.reference.child("users").child(uid).child("email")
                            .setValue(email.trim())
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
                        val uid = res.user?.uid ?: return@addOnSuccessListener
                        val userProfile = mapOf(
                            "email" to email.trim(),
                            "role" to "MEMBER"
                        )
                        db.reference.child("users").child(uid).setValue(userProfile)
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
fun ChatScreen(
    db: FirebaseDatabase,
    userEmail: String,
    userUid: String,
    onSignOut: () -> Unit
) {
    var myRole by remember { mutableStateOf("MEMBER") }
    var draftText by remember { mutableStateOf("") }
    val messages = remember { mutableStateListOf<ChatMessage>() }

    DisposableEffect(userUid) {
        val roleRef = db.reference.child("users").child(userUid).child("role")
        val roleListener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val value = snapshot.getValue(String::class.java)
                if (!value.isNullOrBlank()) {
                    myRole = value
                }
            }
            override fun onCancelled(error: DatabaseError) {}
        }
        roleRef.addValueEventListener(roleListener)

        val msgRef = db.reference.child("messages").limitToLast(50)
        val msgListener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val loaded = mutableListOf<ChatMessage>()
                for (child in snapshot.children) {
                    val id = child.key ?: ""
                    val sender = child.child("senderEmail").getValue(String::class.java) ?: ""
                    val role = child.child("role").getValue(String::class.java) ?: "MEMBER"
                    val text = child.child("text").getValue(String::class.java) ?: ""
                    if (text.isNotBlank()) {
                        loaded.add(ChatMessage(id = id, senderEmail = sender, role = role, text = text))
                    }
                }
                messages.clear()
                messages.addAll(loaded)
            }
            override fun onCancelled(error: DatabaseError) {}
        }
        msgRef.addValueEventListener(msgListener)

        onDispose {
            roleRef.removeEventListener(roleListener)
            msgRef.removeEventListener(msgListener)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text(
                    text = "CRUSIRE Chat",
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "$userEmail • Role: $myRole",
                    color = Color(0xFFA78BFA),
                    fontSize = 12.sp
                )
            }
            TextButton(onClick = onSignOut) {
                Text("Sign Out", color = Color(0xFFF87171))
            }
        }

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(messages, key = { it.id }) { msg ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = "${msg.senderEmail} [${msg.role}]",
                            color = Color(0xFF9CA3AF),
                            fontSize = 11.sp
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = msg.text,
                            color = Color.White,
                            fontSize = 15.sp
                        )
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
            OutlinedTextField(
                value = draftText,
                onValueChange = { draftText = it },
                placeholder = { Text("Message CRUSIRE...") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Button(
                onClick = {
                    val cleanText = draftText.trim()
                    if (cleanText.isNotEmpty()) {
                        val newMsgRef = db.reference.child("messages").push()
                        val payload = mapOf(
                            "senderEmail" to userEmail,
                            "role" to myRole,
                            "text" to cleanText
                        )
                        newMsgRef.setValue(payload)
                        draftText = ""
                    }
                }
            ) {
                Text("Send")
            }
        }
    }
}
