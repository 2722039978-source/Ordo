# Room, Hilt, kotlinx.serialization and OkHttp provide consumer rules. The JSoup
# parsers use direct calls and need no additional keep rules.

# Room derives this implementation's name from the database class at runtime.
-keep,allowoptimization class com.ordo.app.core.database.OrdoDatabase_Impl {
    public <init>();
}
