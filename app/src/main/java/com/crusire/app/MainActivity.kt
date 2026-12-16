package com.crusire.app

import android.os.Bundle
import android.util.Patterns
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.MutableData
import com.google.firebase.database.ServerValue
import com.google.firebase.database.Transaction
import com.google.firebase.database.ValueEventListener

private val ScreenBackground = Color(0xFF0B0D12)
private val PanelBackground = Color(0xFF151922)
private val Accent = Color(0xFF8B5CF6)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, true)

        val services = try {
            FirebaseApp.initializeApp(this)
            FirebaseAuth.getInstance() to FirebaseDatabase.getInstance()
        } catch (_: IllegalStateException) {
            null to null
        }

        setContent {
            CrusireApp(
                auth = services.first,
                database = services.second,
                servicesUnavailable = services.first == null
            )
        }
    }
}

@Composable
private fun CrusireApp(
    auth: FirebaseAuth?,
    database: FirebaseDatabase?,
    servicesUnavailable: Boolean
) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Accent,
            background = ScreenBackground,
            surface = PanelBackground
        )
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = ScreenBackground
        ) {
            if (servicesUnavailable || auth == null || database == null) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    BrandHeader()
                    Spacer(Modifier.height(20.dp))
                    Text(
                        "Firebase could not be initialized. Check the app configuration and try again.",
                        color = MaterialTheme.colorScheme.error
                    )
                }
            } else {
                AuthenticatedApp(auth, database)
            }
        }
    }
}

@Composable
private fun AuthenticatedApp(auth: FirebaseAuth, database: FirebaseDatabase) {
    var user by remember { mutableStateOf(auth.currentUser) }
    var authError by remember { mutableStateOf<String?>(null) }

    DisposableEffect(auth) {
        val listener = FirebaseAuth.AuthStateListener { firebaseAuth ->
            user = firebaseAuth.currentUser
            authError = null
        }
        auth.addAuthStateListener(listener)
        onDispose { auth.removeAuthStateListener(listener) }
    }

    if (user == null) {
        AuthScreen(
            auth = auth,
            error = authError,
            onError = { authError = it }
        )
    } else {
        ChatScreen(
            user = user!!,
            database = database,
            onSignOut = {
                auth.signOut()
                authError = null
            }
        )
    }
}

@Composable
private fun AuthScreen(
    auth: FirebaseAuth,
    error: String?,
    onError: (String?) -> Unit
) {
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var isSignUp by remember { mutableStateOf(false) }
    var isSubmitting by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        BrandHeader()
        Spacer(Modifier.height(28.dp))
        OutlinedTextField(
            value = email,
            onValueChange = { email = it; onError(null) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Email") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email)
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = password,
            onValueChange = { password = it; onError(null) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Password") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
        )
        Spacer(Modifier.height(16.dp))
        if (error != null) {
            Text(error, color = MaterialTheme.colorScheme.error)
            Spacer(Modifier.height(12.dp))
        }
        Button(
            onClick = {
                val cleanEmail = email.trim()
                if (!Patterns.EMAIL_ADDRESS.matcher(cleanEmail).matches()) {
                    onError("Enter a valid email address.")
                } else if (password.length < 6) {
                    onError("Password must be at least 6 characters.")
                } else {
                    isSubmitting = true
                    onError(null)
                    val task = if (isSignUp) {
                        auth.createUserWithEmailAndPassword(cleanEmail, password)
                    } else {
                        auth.signInWithEmailAndPassword(cleanEmail, password)
                    }
                    task.addOnCompleteListener { result ->
                        isSubmitting = false
                        if (!result.isSuccessful) {
                            onError(result.exception?.localizedMessage ?: "Sign-in failed. Try again.")
                        }
                    }
                }
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = !isSubmitting
        ) {
            Text(
                when {
                    isSubmitting -> "Please wait…"
                    isSignUp -> "Create account"
                    else -> "Sign in"
                }
            )
        }
        Spacer(Modifier.height(12.dp))
        TextButton(
            onClick = {
                isSignUp = !isSignUp
                onError(null)
            },
            enabled = !isSubmitting
        ) {
            Text(if (isSignUp) "Already have an account? Sign in" else "New to CRUSIRE? Sign up")
        }
    }
}

@Composable
private fun ChatScreen(user: FirebaseUser, database: FirebaseDatabase, onSignOut: () -> Unit) {
    var messages by remember { mutableStateOf(emptyList<ChatMessage>()) }
    var role by remember { mutableStateOf("user") }
    var chatError by remember { mutableStateOf<String?>(null) }
    var draft by remember { mutableStateOf("") }

    DisposableEffect(database, user.uid) {
        val profileReference = database.getReference("users").child(user.uid)
        val profileListener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                role = snapshot.child("role").getValue(String::class.java) ?: "user"
            }

            override fun onCancelled(error: DatabaseError) {
                chatError = error.message
            }
        }
        profileReference.addValueEventListener(profileListener)
        saveUserProfile(database, user) { message ->
            if (message != null) chatError = message
        }

        val messagesQuery = database.getReference("messages").limitToLast(100)
        val messagesListener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                messages = snapshot.children.mapNotNull { child ->
                    child.getValue(ChatMessage::class.java)?.copy(id = child.key.orEmpty())
                }
                chatError = null
            }

            override fun onCancelled(error: DatabaseError) {
                chatError = error.message
            }
        }
        messagesQuery.addValueEventListener(messagesListener)
        onDispose {
            profileReference.removeEventListener(profileListener)
            messagesQuery.removeEventListener(messagesListener)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("CRUSIRE", color = Accent, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                Text("${user.email.orEmpty()} · $role", color = Color.LightGray, fontSize = 12.sp)
            }
            TextButton(onClick = onSignOut) {
                Text("Sign out")
            }
        }
        Spacer(Modifier.height(12.dp))
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(messages, key = { message -> message.id }) { message ->
                val isMine = message.uid == user.uid
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = if (isMine) Arrangement.End else Arrangement.Start
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth(0.85f)
                            .background(
                                if (isMine) Color(0xFF29213D) else PanelBackground,
                                RoundedCornerShape(14.dp)
                            )
                            .padding(12.dp)
                    ) {
                        Text(
                            if (isMine) "You" else message.email.ifBlank { "CRUSIRE user" },
                            color = Accent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(message.text, color = Color.White)
                    }
                }
            }
        }
        if (chatError != null) {
            Text(chatError!!, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(vertical = 8.dp))
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                modifier = Modifier.weight(1f),
                label = { Text("Message") },
                maxLines = 4
            )
            Spacer(Modifier.size(8.dp))
            Button(
                onClick = {
                    val text = draft.trim()
                    if (text.isNotEmpty()) {
                        database.getReference("messages").push().setValue(
                            mapOf(
                                "uid" to user.uid,
                                "email" to user.email.orEmpty(),
                                "text" to text,
                                "timestamp" to ServerValue.TIMESTAMP
                            )
                        ).addOnCompleteListener { result ->
                            if (result.isSuccessful) {
                                draft = ""
                                chatError = null
                            } else {
                                chatError = result.exception?.localizedMessage ?: "Message could not be sent."
                            }
                        }
                    }
                },
                enabled = draft.isNotBlank()
            ) {
                Text("Send")
            }
        }
    }
}

private fun saveUserProfile(
    database: FirebaseDatabase,
    user: FirebaseUser,
    onResult: (String?) -> Unit
) {
    val profileReference: DatabaseReference = database.getReference("users").child(user.uid)
    profileReference.runTransaction(object : Transaction.Handler {
        override fun doTransaction(currentData: MutableData): Transaction.Result {
            if (currentData.value == null) {
                currentData.child("role").value = "user"
                currentData.child("createdAt").value = ServerValue.TIMESTAMP
            }
            currentData.child("uid").value = user.uid
            currentData.child("email").value = user.email.orEmpty()
            currentData.child("lastSeenAt").value = ServerValue.TIMESTAMP
            return Transaction.success(currentData)
        }

        override fun onComplete(
            error: DatabaseError?,
            committed: Boolean,
            currentData: DataSnapshot?
        ) {
            if (error != null) {
                onResult(error.message)
            } else if (!committed) {
                onResult("Your profile could not be saved.")
            } else {
                onResult(null)
            }
        }
    })
}

@Composable
private fun BrandHeader() {
    Text("CRUSIRE", color = Accent, fontSize = 32.sp, fontWeight = FontWeight.Bold)
    Spacer(Modifier.height(8.dp))
    Text("Chat, connected.", color = Color.LightGray, fontSize = 15.sp)
}

data class ChatMessage(
    var id: String = "",
    var uid: String = "",
    var email: String = "",
    var text: String = "",
    var timestamp: Long = 0L
)
