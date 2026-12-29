package com.jerryblum.mail.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** Where a conversation is filed. The number is stored. */
object Section {
    const val IMPORTANT = 0
    const val ORDERS = 1
    const val CODES = 2
    const val OTHER = 3
}

@Entity(tableName = "threads", indices = [Index("inInbox", "section", "date"), Index("date")])
data class ThreadEntity(
    @PrimaryKey val id: String,
    val sender: String,
    val senderEmail: String,
    val subject: String,
    val snippet: String,
    val date: Long,
    val unread: Boolean,
    val section: Int,
    val inInbox: Boolean,
    val trashed: Boolean,
    val hasAttachment: Boolean,
    val messageCount: Int,
)

@Entity(tableName = "messages", indices = [Index("threadId")])
data class MessageEntity(
    @PrimaryKey val id: String,
    val threadId: String,
    val fromName: String,
    val fromEmail: String,
    val replyTo: String,
    val to: String,
    val cc: String,
    val date: Long,
    val subject: String,
    val snippet: String,
    /** Gmail labels, space separated with a leading and trailing space. */
    val labels: String,
    val rfcId: String,
    val references: String,
    val bulk: Boolean,
    val section: Int,
) {
    fun has(label: String) = labels.contains(" $label ")
}

/** Bodies live apart from headers so lists never read them. */
@Entity(tableName = "bodies")
data class BodyEntity(
    @PrimaryKey val messageId: String,
    val text: String,
    val html: String?,
    val trackers: Int,
)

@Entity(tableName = "attachments", indices = [Index("messageId")])
data class AttachmentEntity(
    @PrimaryKey val key: String,
    val messageId: String,
    val remoteId: String,
    val name: String,
    val mime: String,
    val size: Long,
    val cid: String?,
    val localPath: String? = null,
)

@Entity(tableName = "codes", indices = [Index("date")])
data class CodeEntity(
    @PrimaryKey val messageId: String,
    val threadId: String,
    val code: String,
    val sender: String,
    val date: Long,
)

@Entity(tableName = "orders", indices = [Index("orderNumber"), Index("trackingNumber")])
data class OrderEntity(
    @PrimaryKey val id: String,
    val threadId: String,
    val merchant: String,
    val item: String?,
    val imageUrl: String?,
    val orderNumber: String?,
    val trackingNumber: String?,
    val trackingUrl: String?,
    /** One of [OrderStage]. */
    val stage: Int,
    val expectedDay: Long?,
    val window: String?,
    val updated: Long,
    val remind: Boolean = true,
    val remindedFor: Long? = null,
)

object OrderStage {
    const val ORDERED = 0
    const val SHIPPED = 1
    const val OUT_FOR_DELIVERY = 2
    const val DELIVERED = 3
}

/** A change made on the phone that Gmail has not heard about yet. */
@Entity(tableName = "ops", indices = [Index("threadId")])
data class OpEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val threadId: String,
    val type: String,
    val notBefore: Long,
)

@Entity(tableName = "drafts")
data class DraftEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val to: String = "",
    val cc: String = "",
    val bcc: String = "",
    val subject: String = "",
    val body: String = "",
    val quoteText: String = "",
    val quoteHtml: String = "",
    val threadId: String? = null,
    val inReplyTo: String = "",
    val references: String = "",
    val attachments: String = "[]",
    val state: String = DraftState.EDITING,
    val sendAfter: Long = 0,
    val updated: Long = 0,
)

object DraftState {
    const val EDITING = "editing"
    const val QUEUED = "queued"
    const val SENDING = "sending"
    /** The connection dropped mid-send. Only the user may decide to try again. */
    const val UNSURE = "unsure"
    const val FAILED = "failed"
}

@Fts4(tokenizer = "unicode61")
@Entity(tableName = "search")
data class SearchEntity(val threadId: String, val people: String, val subject: String, val body: String)

data class Contact(val fromName: String, val fromEmail: String)

@Dao
interface MailDao {
    @Query("SELECT * FROM threads WHERE inInbox = 1 AND section = :section ORDER BY date DESC LIMIT :limit")
    fun inbox(section: Int, limit: Int): Flow<List<ThreadEntity>>

    @Query("SELECT COUNT(*) FROM threads WHERE inInbox = 1 AND section = 0 AND unread = 1")
    fun unreadImportant(): Flow<Int>

    @Query("SELECT * FROM threads WHERE id = :id")
    fun threadFlow(id: String): Flow<ThreadEntity?>

    @Query("SELECT * FROM threads WHERE id = :id")
    suspend fun thread(id: String): ThreadEntity?

    @Query("SELECT id FROM threads WHERE inInbox = 1 AND date >= :since")
    suspend fun inboxIdsSince(since: Long): List<String>

    @Query("SELECT MIN(date) FROM threads WHERE inInbox = 1")
    suspend fun oldestInbox(): Long?

    @Query("SELECT * FROM messages WHERE threadId = :id ORDER BY date")
    fun messagesFlow(id: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE threadId = :id ORDER BY date")
    suspend fun messages(id: String): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE id = :id")
    suspend fun message(id: String): MessageEntity?

    @Query("SELECT b.* FROM bodies b JOIN messages m ON m.id = b.messageId WHERE m.threadId = :id")
    fun bodiesFlow(id: String): Flow<List<BodyEntity>>

    @Query("SELECT * FROM bodies WHERE messageId = :id")
    suspend fun body(id: String): BodyEntity?

    @Query("SELECT a.* FROM attachments a JOIN messages m ON m.id = a.messageId WHERE m.threadId = :id")
    fun attachmentsFlow(id: String): Flow<List<AttachmentEntity>>

    @Query("SELECT * FROM attachments WHERE messageId = :id")
    suspend fun attachments(id: String): List<AttachmentEntity>

    @Query("SELECT * FROM attachments WHERE `key` = :key")
    suspend fun attachment(key: String): AttachmentEntity?

    @Query("UPDATE attachments SET localPath = :path WHERE `key` = :key")
    suspend fun setAttachmentPath(key: String, path: String?)

    @Upsert suspend fun putThread(t: ThreadEntity)
    @Upsert suspend fun putMessages(m: List<MessageEntity>)
    @Upsert suspend fun putBodies(b: List<BodyEntity>)
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun putAttachments(a: List<AttachmentEntity>)
    @Upsert suspend fun putCode(c: CodeEntity)
    @Upsert suspend fun putOrder(o: OrderEntity)

    @Query("DELETE FROM threads WHERE id = :id") suspend fun deleteThread(id: String)
    @Query("DELETE FROM messages WHERE id = :id") suspend fun deleteMessage(id: String)
    @Query("DELETE FROM bodies WHERE messageId = :id") suspend fun deleteBody(id: String)
    @Query("DELETE FROM attachments WHERE messageId = :id") suspend fun deleteAttachments(id: String)
    @Query("DELETE FROM codes WHERE messageId = :id") suspend fun deleteCode(id: String)

    @Query(
        "SELECT c.* FROM codes c JOIN threads t ON t.id = c.threadId WHERE t.trashed = 0 ORDER BY c.date DESC LIMIT 30"
    )
    fun codes(): Flow<List<CodeEntity>>

    @Query("SELECT * FROM orders ORDER BY COALESCE(expectedDay, 9999999), updated DESC")
    fun orders(): Flow<List<OrderEntity>>

    @Query("SELECT * FROM codes WHERE messageId = :messageId") suspend fun code(messageId: String): CodeEntity?

    @Query("SELECT * FROM orders") suspend fun allOrders(): List<OrderEntity>

    @Query("UPDATE orders SET remind = :on WHERE id = :id") suspend fun setRemind(id: String, on: Boolean)
    @Query("UPDATE orders SET remindedFor = :day WHERE id = :id") suspend fun setReminded(id: String, day: Long)

    @Insert suspend fun addOp(op: OpEntity): Long
    @Query("SELECT * FROM ops ORDER BY id") suspend fun ops(): List<OpEntity>
    @Query("SELECT * FROM ops WHERE threadId = :id ORDER BY id") suspend fun opsFor(id: String): List<OpEntity>
    @Query("DELETE FROM ops WHERE id = :id") suspend fun deleteOp(id: Long): Int

    @Upsert suspend fun putDraft(d: DraftEntity): Long
    @Query("SELECT * FROM drafts WHERE id = :id") suspend fun draft(id: Long): DraftEntity?
    @Query("SELECT * FROM drafts ORDER BY updated DESC") fun drafts(): Flow<List<DraftEntity>>
    @Query("SELECT * FROM drafts WHERE state = :state") suspend fun draftsIn(state: String): List<DraftEntity>
    @Query("UPDATE drafts SET state = :state WHERE id = :id") suspend fun setDraftState(id: Long, state: String)
    @Query("UPDATE drafts SET state = :to WHERE id = :id AND state = :from")
    suspend fun moveDraft(id: Long, from: String, to: String): Int
    @Query("DELETE FROM drafts WHERE id = :id") suspend fun deleteDraft(id: Long)

    @Query("DELETE FROM search WHERE threadId = :id") suspend fun unindex(id: String)
    @Insert suspend fun index(s: SearchEntity)

    @Query(
        """SELECT * FROM threads WHERE trashed = 0 AND id IN
           (SELECT threadId FROM search WHERE search MATCH :match) ORDER BY date DESC LIMIT 100"""
    )
    fun search(match: String): Flow<List<ThreadEntity>>

    @Query("SELECT * FROM threads WHERE trashed = 0 AND id IN (:ids) ORDER BY date DESC")
    fun threadsByIds(ids: List<String>): Flow<List<ThreadEntity>>

    @Query(
        """SELECT fromName, fromEmail FROM messages
           WHERE bulk = 0 AND fromEmail != '' AND (fromName LIKE '%' || :q || '%' OR fromEmail LIKE :q || '%')
           GROUP BY fromEmail ORDER BY COUNT(*) DESC, MAX(date) DESC LIMIT 4"""
    )
    suspend fun contacts(q: String): List<Contact>
}

@Database(
    entities = [
        ThreadEntity::class, MessageEntity::class, BodyEntity::class, AttachmentEntity::class, CodeEntity::class,
        OrderEntity::class, OpEntity::class, DraftEntity::class, SearchEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class MailDb : RoomDatabase() {
    abstract fun dao(): MailDao

    companion object {
        fun open(context: Context) = Room.databaseBuilder(context, MailDb::class.java, "mail.db").build()
    }
}
