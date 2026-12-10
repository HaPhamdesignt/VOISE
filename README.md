# SmartPay Voice V0.1 demo

Android notification-listener prototype: detect selected app payment messages, speak amounts in Vietnamese, and record a daily local report.

**Build:** GitHub Actions > Build SmartPay Voice APK > latest successful run > Artifacts > SmartPayVoice-V0.1-debug-apk. Download ZIP, extract app-debug.apk, install on Android. The debug APK is for development/testing only.

**Setup:** Enable Android Notification access for SmartPay Voice, choose official installed banking/wallet apps, allow notifications in the banking apps, and test with actual redacted notification samples. Some Android versions block access for sideloaded apps until **Allow restricted settings** is enabled for this application. Do not give this permission to untrusted apps.

**Limitations:** generic conservative parser has NOT been validated against ZaloPay, MoMo, TPBank, Vietcombank and VietinBank. The app does not validate settlement with the bank; treat notifications as unverified signals, not proof of payment. Deduplication may fail on updated notifications. Reports sum local captured amounts, not verified revenue. Speech depends on the Vietnamese TTS engine installed on the phone. No login, password, OTP or bank balance collected. Do not use real bank notifications for development without permission and redaction.
