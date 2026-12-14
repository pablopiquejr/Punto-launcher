# LiteRT-LM llama a estas clases desde código nativo (JNI) y las serializa con Gson: no se pueden renombrar ni quitar.
-keep class com.google.ai.edge.litertlm.** { *; }
-keep class com.google.ai.edge.litert.** { *; }
-dontwarn com.google.ai.edge.**
