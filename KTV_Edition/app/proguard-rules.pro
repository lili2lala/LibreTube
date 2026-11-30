# SkyTube KTV Edition ProGuard rules
-dontobfuscate

-keep class org.schabi.newpipe.extractor.timeago.patterns.** { *; }
-keep class org.mozilla.javascript.** { *; }

-dontwarn java.awt.**
-dontwarn javax.swing.**
-dontwarn org.slf4j.impl.StaticLoggerBinder

# New Rhino warnings
-dontwarn java.beans.BeanDescriptor
-dontwarn java.beans.BeanInfo
-dontwarn java.beans.IntrospectionException
-dontwarn java.beans.Introspector
-dontwarn java.beans.PropertyDescriptor

# jsoup re2j warnings
-dontwarn com.google.re2j.Matcher
-dontwarn com.google.re2j.Pattern
