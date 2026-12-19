-dontwarn io.github.libxposed.annotation.**
-keep public class tools.alamobile.mod.AlaMobileModule {
    public <init>();
}
-keep class tools.alamobile.mod.NativeBridge {
    native <methods>;
}
-keep class tools.alamobile.mod.livery.LiveryNativePng {
    *;
}
