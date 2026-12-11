# R8 rules for the release build. Libraries ship their own consumer rules (Room, CameraX,
# ML Kit, androidx.sqlite); only what they cannot know belongs here.

# Readable crash traces from Play Console.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Bouncy Castle is used through java.security providers and names classes it may not ship.
-dontwarn org.bouncycastle.**
-dontwarn javax.naming.**
