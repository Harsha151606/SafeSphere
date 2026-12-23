# SafeSphere SMS troubleshooting patch

Your alert is already being stored in MySQL, so do not change the database or Spring Boot alert endpoint to fix SMS.

## Change 1 — Add a dedicated sender

Copy `SmsAlertSender.kt` into:
`android/app/src/main/java/com/safesphere/app/SmsAlertSender.kt`

It checks permission, empty contacts, and common submission errors. It distinguishes SMS submission from confirmed delivery.

## Change 2 — Replace the existing SMS block

In `MainActivity.kt`, find the block that starts approximately like this:

```kotlin
val smsPermission = ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED
if (smsPermission && contacts.isNotEmpty()) {
    runCatching {
        val sms = context.getSystemService(SmsManager::class.java)
        contacts.forEach { c -> sms.sendTextMessage(c.phone, null, smsMessage, null, null) }
    }
    status = "Alert ${alert.id} acknowledged by backend. SMS delivery is not confirmed."
} else {
    status = "Alert ${alert.id} saved by backend. SMS permission or saved contacts are missing."
}
```

Replace that block with:

```kotlin
when (val smsResult = SmsAlertSender.send(context, contacts, smsMessage)) {
    is SmsSendResult.Submitted -> {
        status = "SOS alert ${alert.id} saved. Android accepted SMS requests for ${smsResult.recipients} contact(s); delivery is not confirmed."
    }
    is SmsSendResult.Failed -> {
        status = "SOS alert ${alert.id} saved in the backend, but SMS was not submitted: ${smsResult.reason}"
    }
}
```

Keep the existing `runCatching { ApiClient.api.createAlert(...) }` block. This patch only changes SMS handling.

## Check the manifest

In `android/app/src/main/AndroidManifest.xml`, ensure this permission is above `<application>`:

```xml
<uses-permission android:name="android.permission.SEND_SMS" />
```

The app must request runtime permission too. If Android denied it, go to Settings → Apps → SafeSphere → Permissions and allow SMS if the device permits it.

## Test checklist

1. Use a physical Android phone with an active SIM. Emulator SMS behavior varies.
2. Load trusted contacts from the backend and verify each number is correct, preferably with country code such as `+91XXXXXXXXXX`.
3. Grant SMS permission.
4. Trigger a test SOS only with a consenting contact.
5. Verify the alert row exists in MySQL and inspect the app status message.
6. If Android accepts the request but the SMS is not received, check SIM service, carrier restrictions, balance/plan, number format, and device SMS capability. `sendTextMessage()` without sent/delivery `PendingIntent`s cannot report actual delivery.

## Safety / production note

This direct SMS implementation is for a controlled prototype. Google Play restricts SMS permissions for many app categories; review current policy before distribution. A production emergency service should use explicit consent, secure backend authentication, audit trails, and delivery/acknowledgement states. Never label a request as delivered merely because the API stored it.
