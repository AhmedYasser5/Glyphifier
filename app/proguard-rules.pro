# R8 rules for the release build.
#
# The build script has referenced this file since the project was created, but with
# `isMinifyEnabled = false` it was never read — so it did not exist. Turning R8 on is what made it
# real, and an incomplete rule here fails at *runtime*, not at build time: R8 will happily strip
# something only reflection uses and the app dies later, usually on a path a smoke test misses.
# Everything below is therefore deliberate rather than copied.

# --- Nothing's Glyph SDK ------------------------------------------------------------------------
# A local AAR with no consumer rules of its own. `GlyphMatrixManager.getInstance()` hands back a
# process-wide singleton, callbacks are dispatched across a bound service, and the surface was only
# ever mapped by `javap` — there is no source to check what it reflects on. Keeping the whole
# package costs a few KB and removes a class of failure that would present as "the panel just does
# not light", which is exactly the symptom this project has spent the longest chasing.
-keep class com.nothing.ketchum.** { *; }
-dontwarn com.nothing.ketchum.**

# --- kotlinx.serialization ----------------------------------------------------------------------
# Recent versions ship consumer rules, so this is a belt-and-braces layer over the parts that
# matter here: the generated `$$serializer` classes and the `Companion.serializer()` accessors for
# every @Serializable type in the app.
#
# Note the *JSON format is safe from obfuscation by construction* — the sealed hierarchies name
# their discriminators explicitly with @SerialName ("call", "keyword", "any", "seconds", "loops",
# "ongoing"), and property names are baked into the compile-time-generated descriptors as string
# literals rather than read from reflection. So renaming classes cannot silently change what
# `rules.json` looks like on disk.
-keepattributes *Annotation*, InnerClasses
-keep,includedescriptorclasses class dev.glyphifier.app.**$$serializer { *; }
-keepclassmembers class dev.glyphifier.app.** {
    *** Companion;
}
-keepclasseswithmembers class dev.glyphifier.app.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# --- ViewModels ---------------------------------------------------------------------------------
# Constructed reflectively: `AndroidViewModelFactory` calls `Constructor.newInstance(application)`.
# That path was visible in a real crash stack earlier in this project, so it is not theoretical —
# without the constructor kept, every screen dies with "Cannot create an instance of class ...".
-keepclassmembers class * extends androidx.lifecycle.ViewModel {
    <init>(...);
}

# Components named in the manifest — the Activity, the notification listener and the Glyph Toy
# service — are kept by R8 automatically from the merged manifest, so they need nothing here.
