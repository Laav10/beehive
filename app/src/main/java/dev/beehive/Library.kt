package dev.beehive

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Entity(tableName = "collections")
data class CollectionRow(@PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String)

@Entity(tableName = "items", indices = [Index(value = ["uri"], unique = true)])
data class ItemRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val uri: String,
    val name: String,
    val mime: String,
    val size: Long = -1,
    val modified: Long = -1,
    val hash: String? = null,
    val mediaUri: String? = null,
    val camera: Boolean = false,
    val available: Boolean = true,
    val ocrText: String = "",
    val scannedHash: String? = null,
    val friendMatch: Boolean = false,
    val faceReview: Boolean = false,
    val dateHint: String? = null,
    val cleanupChoice: String = "",
    val visualHash: String? = null,
    val faceStamp: String? = null
)

// Scan writes only these fields, so a decision made during a long scan stays intact.
data class ScanMetadataRow(
    @PrimaryKey val id: Long,
    val name: String, val mime: String, val size: Long, val modified: Long,
    val hash: String?, val mediaUri: String?, val camera: Boolean,
    val available: Boolean, val ocrText: String, val scannedHash: String?,
    val friendMatch: Boolean, val faceReview: Boolean, val dateHint: String?,
    val visualHash: String?, val faceStamp: String?
)

fun ItemRow.scanMetadata() = ScanMetadataRow(id, name, mime, size, modified, hash,
    mediaUri, camera, available, ocrText, scannedHash, friendMatch, faceReview, dateHint,
    visualHash, faceStamp)

@Entity(tableName = "membership", primaryKeys = ["collectionId", "itemId"],
    indices = [Index("itemId")])
data class MembershipRow(val collectionId: Long, val itemId: Long)

@Entity(tableName = "suggestions", primaryKeys = ["itemId", "category"])
data class SuggestionRow(val itemId: Long, val category: String)

// An explicit user decision always wins over the next scan's suggestions.
@Entity(tableName = "corrections", primaryKeys = ["itemId", "category"])
data class CorrectionRow(val itemId: Long, val category: String, val included: Boolean)

@Fts4
@Entity(tableName = "item_search")
data class SearchRow(@PrimaryKey @ColumnInfo(name = "rowid") val rowId: Long, val text: String)

@Dao
interface LibraryDao {
    @Query("SELECT * FROM collections ORDER BY name COLLATE NOCASE") fun collections(): List<CollectionRow>
    @Insert fun insertCollection(row: CollectionRow): Long
    @Update fun updateCollection(row: CollectionRow)
    @Query("SELECT * FROM items WHERE uri = :uri LIMIT 1") fun item(uri: String): ItemRow?
    @Query("SELECT * FROM items WHERE mediaUri = :uri LIMIT 1") fun itemByMediaUri(uri: String): ItemRow?
    @Query("SELECT * FROM items ORDER BY id") fun allItems(): List<ItemRow>
    @Query("SELECT itemId FROM membership WHERE collectionId = :collectionId") fun membershipIds(collectionId: Long): List<Long>
    @Query("UPDATE items SET faceStamp = NULL WHERE mime LIKE 'image/%'") fun invalidateFaceScans()
    @Insert fun insertItem(row: ItemRow): Long
    @Insert fun insertItems(rows: List<ItemRow>): List<Long>
    @Update fun updateItem(row: ItemRow)
    @Update fun updateItems(rows: List<ItemRow>)
    @Update(entity = ItemRow::class) fun updateScanMetadata(row: ScanMetadataRow)
    @Query("UPDATE items SET hash = :hash WHERE id = :id") fun setHash(id: Long, hash: String?)
    @Query("UPDATE items SET visualHash = :hash WHERE id = :id") fun setVisualHash(id: Long, hash: String?)
    @Query("UPDATE items SET friendMatch = :matched, faceReview = :review WHERE id = :id")
    fun setFaceState(id: Long, matched: Boolean, review: Boolean)
    @Query("UPDATE items SET available = :available WHERE id = :id")
    fun setAvailable(id: Long, available: Boolean)
    @Query("UPDATE items SET available = 0, cleanupChoice = 'trashed' WHERE id = :id")
    fun markTrashed(id: Long)
    @Query("UPDATE items SET cleanupChoice = 'keep' WHERE id = :id AND cleanupChoice = 'trashed'")
    fun markRestored(id: Long)
    @Query("""UPDATE items SET ocrText = :text, scannedHash = :stamp,
        friendMatch = :friend, faceReview = :review, dateHint = :dateHint,
        visualHash = :visualHash, faceStamp = :faceStamp WHERE id = :id""")
    fun setImageAnalysis(id: Long, text: String, stamp: String?, friend: Boolean,
                         review: Boolean, dateHint: String?, visualHash: String?, faceStamp: String?)
    @Query("SELECT items.* FROM items JOIN membership ON items.id = membership.itemId WHERE membership.collectionId = :collectionId ORDER BY items.id")
    fun items(collectionId: Long): List<ItemRow>
    @Insert(onConflict = OnConflictStrategy.IGNORE) fun add(row: MembershipRow)
    @Delete fun remove(row: MembershipRow)
    @Query("SELECT * FROM suggestions WHERE itemId = :itemId") fun suggestions(itemId: Long): List<SuggestionRow>
    @Query("SELECT * FROM suggestions") fun allSuggestions(): List<SuggestionRow>
    @Query("DELETE FROM suggestions WHERE itemId = :itemId") fun clearSuggestions(itemId: Long)
    @Query("DELETE FROM suggestions WHERE itemId = :itemId AND category = 'People'")
    fun clearPeopleSuggestion(itemId: Long)
    @Insert fun suggest(rows: List<SuggestionRow>)
    @Query("SELECT * FROM corrections WHERE itemId = :itemId") fun corrections(itemId: Long): List<CorrectionRow>
    @Query("SELECT * FROM corrections") fun allCorrections(): List<CorrectionRow>
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun correct(row: CorrectionRow)
    @Query("DELETE FROM item_search WHERE rowid = :itemId") fun clearSearch(itemId: Long)
    @Insert fun index(row: SearchRow)
    @Insert fun indexRows(rows: List<SearchRow>)
    @Query("SELECT rowid FROM item_search WHERE item_search MATCH :query") fun search(query: String): List<Long>
}

@Database(entities = [CollectionRow::class, ItemRow::class, MembershipRow::class,
    SuggestionRow::class, CorrectionRow::class, SearchRow::class], version = 3, exportSchema = false)
abstract class Library : RoomDatabase() {
    abstract fun dao(): LibraryDao
    companion object {
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE items ADD COLUMN visualHash TEXT")
            }
        }
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE items ADD COLUMN faceStamp TEXT")
            }
        }

        fun open(context: Context): Library = Room.databaseBuilder(context,
            Library::class.java, "gallery-keeper.db")
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3).build()
    }
}

object Categories {
    val all = listOf("People", "Slides & Notes", "Tickets", "Receipts")

    fun suggested(text: String): Set<String> {
        val words = text.lowercase()
        val found = mutableSetOf<String>()
        fun count(vararg terms: String) = terms.count { words.contains(it) }
        if (count("subtotal", "total paid", "gst", "tax invoice", "receipt", "amount paid", "payment method") >= 2 ||
            (words.contains("receipt") && count("total", "paid", "amount") >= 1)) found += "Receipts"
        if (count("boarding pass", "ticket number", "booking reference", "pnr", "departure", "arrival", "seat number", "admit one") >= 2 ||
            count("boarding pass", "ticket number", "admit one") >= 1) found += "Tickets"
        if (count("slide", "agenda", "presentation", "speaker notes", "key takeaways", "lecture notes") >= 2 ||
            count("presentation", "speaker notes", "lecture notes") >= 1) found += "Slides & Notes"
        return found
    }

    fun pastDate(text: String): String? {
        return TextInsights.pastEventHint(text)
    }
}
