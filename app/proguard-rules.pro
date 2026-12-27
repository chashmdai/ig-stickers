# Los modelos serializables se resuelven por su serializador generado.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
# Sin registros de depuración en la versión final.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
