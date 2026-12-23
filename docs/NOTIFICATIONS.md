# Notification setup

## Firebase Cloud Messaging

1. In Firebase, create or select a test project and register the Android application ID `com.safesphere.app`. Download its Android configuration into `android/app/google-services.json`. Gradle applies the Google Services plugin only when that file exists. Rebuild and reinstall. Never put a service account file in the app.
2. Enable the Firebase Cloud Messaging HTTP v1 API in the matching Google Cloud project. Grant a dedicated server identity the permission to send FCM messages. Prefer attached workload credentials. For local testing, keep a service-account JSON file outside the repository, accessible only to the API user.
3. In the backend environment, set `FIREBASE_PROJECT_ID` to the project ID. For a local credential file also set `GOOGLE_APPLICATION_CREDENTIALS` to its absolute path. Leave that variable unset with workload identity. Use the README's environment-based API command. The isolated development script disables FCM deliberately.
4. Sign in as the recipient on a Google Play services device, choose **Settings → Enable notifications**, and grant notification permission when requested. The app uses the token API of the pinned Firebase Messaging 24.1.2 SDK. Registration is associated with the signed-in session. Use **Disable notifications** to unregister. If registration fails after a token change, disable and re-enable after reconnecting.
5. Generate the recipient's link code in Profile and pair it when saving the contact on the sender's device. Only test with consenting accounts in a controlled environment. Confirm registration in the recipient's settings. A generic high-priority data message prompts the recipient to open Inbox. Firebase receives the device token and a CHECK_INBOX action, with no coordinates, sender name or phone number.
6. Inspect the sender's alert details. UNPAIRED, NO_DEVICE and NOT_CONFIGURED explain unavailable routes. QUEUED and RETRYING mean an outstanding job. PROVIDER_ACCEPTED records HTTP acceptance only. FAILED is a failed push attempt. A paired contact can still open Inbox and acknowledge even if push failed. Credentials are not bundled and live push must be verified separately.

References include [Firebase Android setup](https://firebase.google.com/docs/cloud-messaging/android/get-started) and [FCM HTTP v1 credentials](https://firebase.google.com/docs/cloud-messaging/send/v1-api).

## SMS modes

The ordinary APK uses [ACTION_SENDTO with smsto](https://developer.android.com/guide/components/intents-common#Messaging). The sender reviews the draft in their SMS app. Opening or abandoning the draft cannot prove submission. Some SMS apps may ignore prefilled body fields. Check the number and content before sending.

The [Google Play SMS permission policy](https://support.google.com/googleplay/android-developer/answer/10208820?hl=en) lists physical safety and emergency alerts as a possible exception. Eligibility requires meeting the current declaration, review and permitted-use requirements. Do not distribute the direct build through Play without the required approval. Use the composer build when permission is unavailable or inappropriate.

For a controlled, permitted device build, run this from `android/` with your actual HTTPS host:

```sh
./gradlew :app:assembleDebug -PdirectSms=true -PapiUrl=https://your-api-host/
```

Set a default SMS SIM and check service and carrier charges. In the app, enable automatic SMS in Settings and grant SEND_SMS. The manifest does not request read-SMS, call-log, contacts, or background location permissions. The direct build still needs explicit consent. Android may block restricted permissions depending on installer, device and policy. A SIM-ready check cannot guarantee network coverage, account credit or carrier acceptance.

On a supported handset, the original single fire-and-forget call is replaced by recipient-specific [SmsManager callbacks](https://developer.android.com/reference/android/telephony/SmsManager). The device records creation before invocation, ATTEMPTED before calling Android, ACCEPTED when the call returns, and SENT only on a successful sent callback. A positive supported 3GPP status report with status zero is required for DELIVERED. Missing, ambiguous or unsupported reports remain unconfirmed. Acknowledgement is separately recorded by the API. A failed radio send can be retried up to three total automatic attempts per contact with at least a minute between failures. An ambiguous call is not automatically resent because a duplicate text may already be in flight.

If internet or the API is unavailable, eligible contacts are considered locally at the configured interval. If the API is reachable, the backend determines when each recipient becomes eligible, and an available or accepted push prevents automatic duplicate SMS to that recipient. Manual SMS remains available. Android can delay background retries. With neither supported route, the event remains stored on the phone. Never rely on delivery without checking the recipient directly.
