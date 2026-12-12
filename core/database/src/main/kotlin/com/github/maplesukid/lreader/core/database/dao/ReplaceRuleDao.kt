package com.github.maplesukid.lreader.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.github.maplesukid.lreader.core.database.entity.ReplaceRuleEntity
import kotlinx.coroutines.flow.Flow

@Dao
abstract class ReplaceRuleDao {

    @Query("SELECT * FROM replace_rule ORDER BY sort, id")
    abstract suspend fun all(): List<ReplaceRuleEntity>

    @Query("SELECT * FROM replace_rule ORDER BY sort, id")
    abstract fun observeAll(): Flow<List<ReplaceRuleEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsert(rule: ReplaceRuleEntity): Long

    @Query("DELETE FROM replace_rule WHERE id = :id")
    abstract suspend fun delete(id: Long)

    @Query("DELETE FROM replace_rule")
    abstract suspend fun clear()
}
