const admin = require("firebase-admin");
const { onValueCreated } = require("firebase-functions/v2/database");

admin.initializeApp({
  databaseURL: "https://causeire-943c5-default-rtdb.asia-southeast1.firebasedatabase.app",
});

const database = admin.database();

exports.notifyOnMessage = onValueCreated(
  {
    ref: "direct_messages/{chatId}/{messageId}",
    region: "asia-southeast1",
  },
  async (event) => {
    const message = event.data.val();
    const senderUid = message?.senderUid;
    if (!senderUid) return;

    const { chatId } = event.params;
    const group = await database.ref(`group_chats/${chatId}/participants`).get();
    let recipientUids = Object.keys(message.recipientUids || {});
    if (group.exists()) {
      const participants = group.val() || {};
      if (!participants[senderUid]) return;
      recipientUids = Object.keys(participants);
    } else {
      const membershipChecks = await Promise.all(
        recipientUids.map(async (uid) => {
          const [senderChat, recipientChat] = await Promise.all([
            database.ref(`user_chats/${senderUid}/${uid}`).get(),
            database.ref(`user_chats/${uid}/${senderUid}`).get(),
          ]);
          return senderChat.exists() && recipientChat.exists();
        }),
      );
      recipientUids = recipientUids.filter((_, index) => membershipChecks[index]);
    }

    const recipients = recipientUids.filter((uid) => uid !== senderUid);
    if (recipients.length === 0) return;

    const eligibleRecipients = await Promise.all(
      recipients.map(async (uid) => {
        const [recipientBlock, senderBlock] = await Promise.all([
          database.ref(`user_private/${uid}/blocked/${senderUid}`).get(),
          database.ref(`user_private/${senderUid}/blocked/${uid}`).get(),
        ]);
        return recipientBlock.exists() || senderBlock.exists() ? null : uid;
      }),
    );
    const activeRecipients = eligibleRecipients.filter(Boolean);
    if (activeRecipients.length === 0) return;

    const tokenSnapshots = await Promise.all(
      activeRecipients.map((uid) => database.ref(`device_tokens/${uid}`).get()),
    );
    const tokenOwners = [];
    for (let index = 0; index < tokenSnapshots.length; index += 1) {
      const tokens = tokenSnapshots[index].val() || {};
      for (const token of Object.keys(tokens)) {
        tokenOwners.push({ token, uid: activeRecipients[index] });
      }
    }
    if (tokenOwners.length === 0) return;

    const body = message.text?.trim() || (message.photoBase64 ? "Shared a photo" : "You have a new message.");
    const title = message.senderEmail || "New message";
    for (let offset = 0; offset < tokenOwners.length; offset += 500) {
      const batch = tokenOwners.slice(offset, offset + 500);
      const result = await admin.messaging().sendEachForMulticast({
        tokens: batch.map(({ token }) => token),
        notification: { title, body: body.slice(0, 180) },
        data: { chatId, title, body: body.slice(0, 180) },
        android: { priority: "high" },
      });

      const staleTokens = [];
      result.responses.forEach((response, index) => {
        if (
          !response.success &&
          response.error?.code === "messaging/registration-token-not-registered"
        ) {
          const owner = batch[index];
          staleTokens.push(
            database.ref(`device_tokens/${owner.uid}/${owner.token}`).remove(),
          );
        }
      });
      await Promise.all(staleTokens);
    }
  },
);
