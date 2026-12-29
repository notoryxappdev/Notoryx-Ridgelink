package app.ridgelink.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        NodeEntity::class,
        MessageEntity::class,
        ChannelEntity::class,
        ConversationReadEntity::class,
    ],
    version = 2,
    exportSchema = false,
)
abstract class RidgelinkDatabase : RoomDatabase() {
    abstract fun nodes(): NodeDao
    abstract fun messages(): MessageDao
    abstract fun channels(): ChannelDao
    abstract fun reads(): ConversationReadDao

    companion object {
        fun create(context: Context): RidgelinkDatabase =
            Room.databaseBuilder(context, RidgelinkDatabase::class.java, "ridgelink.db")
                .fallbackToDestructiveMigration()
                .build()
    }
}
