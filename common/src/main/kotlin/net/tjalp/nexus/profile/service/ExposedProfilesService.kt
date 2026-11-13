package net.tjalp.nexus.profile.service

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import net.tjalp.nexus.profile.ProfileEvent
import net.tjalp.nexus.profile.ProfilesService
import net.tjalp.nexus.profile.attachment.AttachmentRegistry
import net.tjalp.nexus.profile.model.ProfileSnapshot
import net.tjalp.nexus.profile.model.ProfilesTable
import net.tjalp.nexus.profile.model.toProfileSnapshot
import net.tjalp.nexus.redis.RedisController
import net.tjalp.nexus.redis.Signals
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.datetime.CurrentTimestamp
import org.jetbrains.exposed.v1.jdbc.*
import org.jetbrains.exposed.v1.jdbc.transactions.suspendTransaction
import java.util.*
import kotlin.time.ExperimentalTime

class ExposedProfilesService(
    private val db: Database?,
    redis: RedisController? = null,
    private val scope: CoroutineScope? = null,
    private val onDatabaseError: (Exception) -> Unit = {},
    private val onRedisError: (Exception) -> Unit = {}
) : ProfilesService {

    private val _updates = MutableSharedFlow<ProfileEvent.Updated>(replay = 0, extraBufferCapacity = 64)
    override val updates: SharedFlow<ProfileEvent.Updated> = _updates.asSharedFlow()

    private val profileCache = hashMapOf<UUID, ProfileSnapshot>()
    private var redis: RedisController? = null
    private var redisSubscriptionJob: Job? = null

    init {
        if (redis != null) connectRedis(redis)
    }

    override fun connectRedis(redis: RedisController) {
        this.redis = redis
        redisSubscriptionJob?.cancel()
        redisSubscriptionJob = scope?.launch {
            try {
                redis.subscribe(Signals.PROFILE_UPDATE).collect { id ->
                    get(id, bypassCache = true)
                }
            } catch (e: Exception) {
                onRedisError(e)
            }
        }
    }

    override suspend fun get(
        id: UUID,
        cache: Boolean,
        bypassCache: Boolean,
        allowCreation: Boolean
    ): ProfileSnapshot? {
        val database = db ?: return null
        return try {
            suspendTransaction(database) {
                if (!bypassCache) profileCache[id]?.let { return@suspendTransaction it }

        val profileRow = if (allowCreation) {
            ProfilesTable.upsertReturning {
                it[ProfilesTable.id] = id
            }.single()
        } else ProfilesTable.selectAll().where(ProfilesTable.id eq id).singleOrNull()

        if (profileRow == null) return@suspendTransaction null

        val attachments = AttachmentRegistry.getAttachments(database, id)
        val profile = profileRow.toProfileSnapshot(attachments)

        _updates.tryEmit(ProfileEvent.Updated(profile.id, profileCache[profile.id], profile))

        if (cache || profileCache.contains(profile.id)) profileCache[profile.id] = profile

        return@suspendTransaction profile
            }
        } catch (e: Exception) {
            onDatabaseError(e)
            null
        }
    }

    override fun getCached(id: UUID): ProfileSnapshot? = profileCache[id]

    @OptIn(ExperimentalTime::class)
    override suspend fun upsert(
        profile: ProfileSnapshot,
        cache: Boolean,
        vararg statements: () -> Unit
    ): ProfileSnapshot {
        val database = db ?: return profile
        return try {
            suspendTransaction(database) {
                ProfilesTable.upsert {
                    it[id] = profile.id
                    it[modifiedAt] = CurrentTimestamp
                }

        statements.forEach { it() }

        val profileRow = ProfilesTable.selectAll().where(ProfilesTable.id eq profile.id).single()
        val attachments = AttachmentRegistry.getAttachments(database, profile.id)
        val profile = profileRow.toProfileSnapshot(attachments)

        _updates.tryEmit(ProfileEvent.Updated(profile.id, profileCache[profile.id], profile))

        if (cache || profileCache.contains(profile.id)) profileCache[profile.id] = profile

        if (redis != null && scope != null) {
            scope.launch {
                try {
                    redis?.publish(Signals.PROFILE_UPDATE, profile.id)
                } catch (e: Exception) {
                    onRedisError(e)
                }
            }
        }

        profile
            }
        } catch (e: Exception) {
            onDatabaseError(e)
            profile
        }
    }

    override suspend fun delete(id: UUID): Boolean {
        val database = db ?: return false
        return try {
            suspendTransaction(database) {
                ProfilesTable.deleteWhere { ProfilesTable.id eq id } > 0
            }
        } catch (e: Exception) {
            onDatabaseError(e)
            false
        }
    }

    override fun uncache(id: UUID): ProfileSnapshot? = profileCache.remove(id)
}