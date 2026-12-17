package com.crusire.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import com.google.firebase.database.ChildEventListener
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import kotlinx.coroutines.launch

data class IncomingMessageAlert(
    val chatId: String,
    val senderName: String,
    val text: String
)

fun observeIncomingMessages(
    currentUserId: String,
    onNewMessage: (IncomingMessageAlert) -> Unit
): Pair<DatabaseReference, ChildEventListener> {
    val dbRef = FirebaseDatabase.getInstance().getReference("chats")
    val appStartTime = System.currentTimeMillis()

    fun handleSnapshot(snapshot: DataSnapshot) {
        val chatId = snapshot.key ?: return
        val lastMessage = snapshot.child("lastMessage").getValue(String::class.java) ?: return
        val senderId = snapshot.child("lastSenderId").getValue(String::class.java) ?: return
        val senderName = snapshot.child("lastSenderName").getValue(String::class.java) ?: "Someone"
        val timestamp = snapshot.child("lastTimestamp").getValue(Long::class.java) ?: 0L

        if (senderId != currentUserId && timestamp > appStartTime) {
            onNewMessage(
                IncomingMessageAlert(
                    chatId = chatId,
                    senderName = senderName,
                    text = lastMessage
                )
            )
        }
    }

    val listener = object : ChildEventListener {
        override fun onChildAdded(snapshot: DataSnapshot, previousChildName: String?) {
            handleSnapshot(snapshot)
        }

        override fun onChildChanged(snapshot: DataSnapshot, previousChildName: String?) {
            handleSnapshot(snapshot)
        }

        override fun onChildRemoved(snapshot: DataSnapshot) {}
        override fun onChildMoved(snapshot: DataSnapshot, previousChildName: String?) {}
        override fun onCancelled(error: DatabaseError) {}
    }

    dbRef.addChildEventListener(listener)
    return dbRef to listener
}

@Composable
fun CrusireMainScaffold(
    currentUserId: String,
    activeChatId: String?,
    onOpenChat: (String) -> Unit,
    content: @Composable (Modifier) -> Unit
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    DisposableEffect(currentUserId, activeChatId) {
        val (ref, listener) = observeIncomingMessages(currentUserId) { alert ->
            if (alert.chatId != activeChatId) {
                scope.launch {
                    val result = snackbarHostState.showSnackbar(
                        message = "${alert.senderName}: ${alert.text}",
                        actionLabel = "View"
                    )
                    if (result == SnackbarResult.ActionPerformed) {
                        onOpenChat(alert.chatId)
                    }
                }
            }
        }

        onDispose {
            ref.removeEventListener(listener)
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        Box(modifier = Modifier.padding(innerPadding)) {
            content(Modifier)
        }
    }
}
