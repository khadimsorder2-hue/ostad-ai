-keep class com.khademul.voiceagent.service.* { *; }
-keep class com.khademul.voiceagent.receiver.* { *; }
-keep class com.khademul.voiceagent.MainActivity { *; }
-keep class com.khademul.voiceagent.WebHubActivity { *; }
-keep class com.khademul.voiceagent.AiChatActivity { *; }
-keep class com.khademul.voiceagent.PermissionCenterActivity { *; }
-keep class com.khademul.voiceagent.storage.ChatStore { *; }
-keep class com.khademul.voiceagent.storage.LocalMemoryDb { *; }
-keep class com.khademul.voiceagent.agent.** { *; }
-keep class com.khademul.voiceagent.model.** { *; }
-keep class com.khademul.voiceagent.voice.OstadOfflineTts {
    native <methods>;
}
-dontwarn org.json.**

-keep class com.khademul.voiceagent.OstadStudioActivity { *; }
