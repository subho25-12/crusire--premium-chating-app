package com.crusire.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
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
import com.google.firebase.auth.FirebaseAuth

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val firebaseReady = try {
            if (FirebaseApp.getApps(this).isEmpty()) {
                FirebaseApp.initializeApp(this)
            }
            FirebaseApp.getInstance()
            true
        } catch (_: Throwable) {
            false
        }

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFF8B5CF6),
                    background = Color(0xFF0B0D12),
                    surface = Color(0xFF151922)
                )
            ) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    if (!firebaseReady) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text("CRUSIRE", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                            Spacer(modifier = Modifier.height(8.dp))
                            Text("Firebase config not active yet — UI ready", color = Color(0xFFA78BFA))
                        }
                        return@Surface
                    }

                    val auth = remember { FirebaseAuth.getInstance() }
                    var currentEmail by remember { mutableStateOf(auth.currentUser?.email) }
                    var email by remember { mutableStateOf("") }
                    var password by remember { mutableStateOf("") }
                    var message by remember { mutableStateOf("") }

                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("CRUSIRE", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                        Spacer(modifier = Modifier.height(8.dp))

                        if (currentEmail != null) {
                            Text("Signed in: $currentEmail", color = Color(0xFFA78BFA))
                            Spacer(modifier = Modifier.height(16.dp))
                            Button(onClick = {
                                auth.signOut()
                                currentEmail = null
                            }) {
                                Text("Sign Out")
                            }
                        } else {
                            OutlinedTextField(
                                value = email,
                                onValueChange = { email = it },
                                label = { Text("Email") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            OutlinedTextField(
                                value = password,
                                onValueChange = { password = it },
                                label = { Text("Password") },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(modifier = Modifier.height(16.dp))
                            Button(
                                onClick = {
                                    message = ""
                                    auth.signInWithEmailAndPassword(email.trim(), password)
                                        .addOnSuccessListener { currentEmail = it.user?.email }
                                        .addOnFailureListener { message = it.localizedMessage ?: "Sign in failed" }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Sign In")
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = {
                                    message = ""
                                    auth.createUserWithEmailAndPassword(email.trim(), password)
                                        .addOnSuccessListener { currentEmail = it.user?.email }
                                        .addOnFailureListener { message = it.localizedMessage ?: "Sign up failed" }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Create Account")
                            }
                        }

                        if (message.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(message, color = Color(0xFFF87171), fontSize = 13.sp)
                        }
                    }
                }
            }
        }
    }
}
