# R8 rules for the app's own code. The Spatial SDK, Compose, AndroidX and kotlinx.coroutines ship
# their consumer rules inside their aars/jars; AGP keeps manifest components (activities, the
# Application) by itself.

# Readable release stack traces: retrace them with app/build/outputs/mapping/release/mapping.txt.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Spatial SDK ECS (orbit/OrbitScene.kt). System.register(Class) - what registerSystem<T>() calls -
# creates the system with Class.getConstructor().newInstance(), and Component.register(Class)
# looks components up by canonical name and requires a public no-argument constructor. The SDK's
# consumer rules keep only that constructor, and only for public subclasses, and let R8 rename the
# class. Keep our components and systems whole and unrenamed so neither path can break; there are
# only a handful and they are small.
-keep class com.example.orcaspatial.p56f38d9d.** extends com.pico.spatial.core.ecs.Component { *; }
-keep class com.example.orcaspatial.p56f38d9d.** extends com.pico.spatial.core.ecs.System { *; }
