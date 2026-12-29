package app.ridgelink.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        NodeEntity::class,
        MessageEntity::class,
        ChannelEntity::class,
        ConversationReadEntity::class,
        WardrivePointEntity::class,
        VoiceNoteEntity::class,
    ],
    version = 4,
    exportSchema = false,
)
abstract class RidgelinkDatabase : RoomDatabase() {
    abstract fun nodes(): NodeDao
    abstract fun messages(): MessageDao
    abstract fun channels(): ChannelDao
    abstract fun reads(): ConversationReadDao
    abstract fun wardrive(): WardriveDao
    abstract fun voiceNotes(): VoiceNoteDao

    companion object {
        fun create(context: Context): RidgelinkDatabase =
            Room.databaseBuilder(context, RidgelinkDatabase::class.java, "ridgelink.db")
                .addMigrations(MIGRATION_3_4)
                .fallbackToDestructiveMigration()
                .build()

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE nodes ADD COLUMN kind TEXT NOT NULL DEFAULT 'COMPANION'")
            }
        }
    }
}
