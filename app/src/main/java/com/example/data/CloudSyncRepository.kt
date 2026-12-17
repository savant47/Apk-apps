package com.example.data

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import androidx.annotation.Keep
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import com.example.R
import com.example.model.HistoryEntry
import com.example.model.StreamingPortal
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.PropertyName
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.ServerTimestamp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

enum class FirestoreOperationType {
  CREATE,
  UPDATE,
  DELETE,
  GET,
  LIST
}

@Keep
@IgnoreExtraProperties
data class CloudTraktProfile(
  @DocumentId val id: String = "",
  val userId: String = "",
  val traktClientId: String = "",
  val traktClientSecret: String = "",
  val traktAccessToken: String = "",
  val traktRefreshToken: String = "",
  val traktTokenExpiresAtMs: Long = 0L,
  val traktUsername: String = "",
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CloudAppSettings(
  @DocumentId val id: String = "",
  val userId: String = "",
  val showBrowserTab: Boolean = true,
  val showTraktTab: Boolean = true,
  val showMatchesTab: Boolean = true,
  val watchedEpisodes: List<String> = emptyList(),
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CloudWatchHistoryEntry(
  @DocumentId val id: String = "",
  val userId: String = "",
  val title: String = "",
  val url: String = "",
  val portalId: String = "",
  val seasonNumber: Int = 0,
  val episodeNumber: Int = 0,
  @get:PropertyName("series")
  @PropertyName("series")
  val isSeries: Boolean = false,
  val serverName: String = "",
  val serverIndex: Int = -1,
  val serverEmbedUrl: String = "",
  val qualityId: String = "",
  val positionMs: Long = 0L,
  val durationMs: Long = 0L,
  val timestampMs: Long = 0L,
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CloudPlaybackProgress(
  @DocumentId val id: String = "",
  val userId: String = "",
  val contentKey: String = "",
  val displayTitle: String = "",
  val positionMs: Long = 0L,
  val durationMs: Long = 0L,
  val updatedAtMs: Long = 0L,
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null
)

data class CloudRestoreSummary(
  val traktRestored: Boolean = false,
  val settingsRestored: Boolean = false,
  val historyRestoredCount: Int = 0,
  val progressRestoredCount: Int = 0,
  val cloudHadData: Boolean = false
)

private tailrec fun Context?.findActivityForCredential(): Activity? = when (this) {
  is Activity -> this
  is ContextWrapper -> baseContext.findActivityForCredential()
  else -> null
}

class CloudSyncRepository(private val db: FirebaseFirestore) {

  constructor(context: Context) : this(
    FirebaseFirestore.getInstance(
      context.applicationContext.getString(R.string.firestore_database_id)
    )
  )

  private val auth = Firebase.auth

  fun currentUser(): FirebaseUser? = auth.currentUser

  private fun requireUserId(): String {
    return auth.currentUser?.uid
      ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
  }

  private fun handleFirestoreError(
    exception: Exception,
    operationType: FirestoreOperationType,
    path: String
  ) {
    val user = auth.currentUser
    val providerArray = JSONArray()
    user?.providerData?.forEach { info ->
      providerArray.put(
        JSONObject().apply {
          put("providerId", info.providerId)
          put("displayName", info.displayName ?: "")
          put("email", info.email ?: "")
        }
      )
    }
    val payload = JSONObject().apply {
      put("error", exception.localizedMessage ?: exception.message ?: "Unknown Firestore error")
      put("operationType", operationType.name.lowercase())
      put("path", path)
      put(
        "authInfo",
        JSONObject().apply {
          put("userId", user?.uid ?: "unauthenticated")
          put("email", user?.email ?: "")
          put("emailVerified", user?.isEmailVerified ?: false)
          put("isAnonymous", user?.isAnonymous ?: false)
          put("providerInfo", providerArray)
        }
      )
    }
    Log.e(TAG_FIRESTORE_ERR, payload.toString(), exception)
    AppDiagnosticsLogger.log("CloudSync", "Firestore ${operationType.name} error on $path: ${exception.message}")
  }

  // =========================================================================
  // GOOGLE SIGN-IN & SIGN-OUT VIA JETPACK CREDENTIAL MANAGER
  // =========================================================================

  fun attemptAutoSignIn(
    context: Context,
    scope: CoroutineScope,
    onAuthSuccess: () -> Unit = {},
    onUnauthenticated: () -> Unit = {}
  ) {
    if (auth.currentUser != null) {
      onAuthSuccess()
      return
    }
    val activity = context.findActivityForCredential() ?: run {
      onUnauthenticated()
      return
    }
    val clientId = try {
      context.getString(R.string.default_web_client_id)
    } catch (_: Exception) {
      onUnauthenticated()
      return
    }
    val credentialManager = CredentialManager.create(activity)
    val googleIdOption = GetGoogleIdOption.Builder()
      .setFilterByAuthorizedAccounts(true)
      .setServerClientId(clientId)
      .setAutoSelectEnabled(true)
      .build()
    val request = GetCredentialRequest.Builder()
      .addCredentialOption(googleIdOption)
      .build()

    scope.launch {
      try {
        val credential = credentialManager.getCredential(activity, request).credential
        if (credential is CustomCredential && credential.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
          val idToken = GoogleIdTokenCredential.createFrom(credential.data).idToken
          auth.signInWithCredential(GoogleAuthProvider.getCredential(idToken, null)).await()
          onAuthSuccess()
        } else {
          onUnauthenticated()
        }
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        onUnauthenticated()
      }
    }
  }

  fun signInWithGoogle(
    context: Context,
    scope: CoroutineScope,
    onAuthSuccess: () -> Unit,
    onAuthError: (String) -> Unit,
    onAuthCancelled: () -> Unit = {}
  ) {
    val activity = context.findActivityForCredential() ?: run {
      onAuthError("تعذر فتح تسجيل الدخول بدون نافذة نشاط نشطة")
      return
    }
    val clientId = try {
      context.getString(R.string.default_web_client_id)
    } catch (_: Exception) {
      onAuthError("إعدادات تسجيل الدخول بجوجل غير مكتملة (default_web_client_id)")
      return
    }
    val credentialManager = CredentialManager.create(activity)
    val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = clientId).build()
    val request = GetCredentialRequest.Builder()
      .addCredentialOption(signInOption)
      .build()

    scope.launch {
      try {
        val credential = credentialManager.getCredential(activity, request).credential
        if (credential is CustomCredential && credential.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
          val idToken = GoogleIdTokenCredential.createFrom(credential.data).idToken
          auth.signInWithCredential(GoogleAuthProvider.getCredential(idToken, null)).await()
          onAuthSuccess()
        } else {
          onAuthError("نوع بيانات الاعتماد المستلم غير متوقع")
        }
      } catch (e: GetCredentialCancellationException) {
        Log.w(TAG_AUTH, "Google Sign-In cancelled or dismissed: ${e.message}", e)
        onAuthCancelled()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e(TAG_AUTH, "Google Sign-In failed", e)
        onAuthError(e.localizedMessage ?: "فشل تسجيل الدخول عبر Google")
      }
    }
  }

  fun signOut(
    context: Context,
    scope: CoroutineScope,
    onSignOutComplete: () -> Unit = {}
  ) {
    val credentialManager = CredentialManager.create(context.applicationContext)
    scope.launch {
      withContext(NonCancellable) {
        try {
          credentialManager.clearCredentialState(ClearCredentialStateRequest())
        } catch (e: Exception) {
          Log.w(TAG_AUTH, "Failed to clear credential state: ${e.message}")
        } finally {
          auth.signOut()
          onSignOutComplete()
        }
      }
    }
  }

  // =========================================================================
  // CLOUD SYNC MUTATIONS (Strict Parity with /firestore.rules)
  // =========================================================================

  suspend fun syncTraktProfile(
    clientId: String,
    clientSecret: String,
    accessToken: String,
    refreshToken: String,
    expiresAtMs: Long,
    username: String
  ): Result<Unit> {
    var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/sync_state/trakt_profile"
    var opType = FirestoreOperationType.UPDATE
    return try {
      val uid = requireUserId()
      val docRef = db.collection("users").document(uid)
        .collection("sync_state").document("trakt_profile")
      docPath = docRef.path

      val existing = docRef.get().await()
      val baseFields = mapOf(
        "traktClientId" to clientId.trim().take(256),
        "traktClientSecret" to clientSecret.trim().take(256),
        "traktAccessToken" to accessToken.trim().take(1024),
        "traktRefreshToken" to refreshToken.trim().take(1024),
        "traktTokenExpiresAtMs" to expiresAtMs.coerceAtLeast(0L),
        "traktUsername" to username.trim().take(128),
        "updatedAt" to FieldValue.serverTimestamp()
      )
      if (existing.exists()) {
        opType = FirestoreOperationType.UPDATE
        docRef.update(baseFields).await()
      } else {
        opType = FirestoreOperationType.CREATE
        val createPayload = HashMap<String, Any>(baseFields).apply {
          put("userId", uid)
          put("createdAt", FieldValue.serverTimestamp())
        }
        docRef.set(createPayload).await()
      }
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, opType, docPath)
      Result.failure(e)
    }
  }

  suspend fun syncAppSettings(
    showBrowserTab: Boolean,
    showTraktTab: Boolean,
    showMatchesTab: Boolean,
    watchedEpisodes: Set<String>
  ): Result<Unit> {
    var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/sync_state/app_settings"
    var opType = FirestoreOperationType.UPDATE
    return try {
      val uid = requireUserId()
      val docRef = db.collection("users").document(uid)
        .collection("sync_state").document("app_settings")
      docPath = docRef.path

      val safeWatched = watchedEpisodes
        .asSequence()
        .map { it.trim() }
        .filter { it.isNotBlank() }
        .distinct()
        .take(1000)
        .toList()

      val existing = docRef.get().await()
      val baseFields = mapOf(
        "showBrowserTab" to showBrowserTab,
        "showTraktTab" to showTraktTab,
        "showMatchesTab" to showMatchesTab,
        "watchedEpisodes" to safeWatched,
        "updatedAt" to FieldValue.serverTimestamp()
      )
      if (existing.exists()) {
        opType = FirestoreOperationType.UPDATE
        docRef.update(baseFields).await()
      } else {
        opType = FirestoreOperationType.CREATE
        val createPayload = HashMap<String, Any>(baseFields).apply {
          put("userId", uid)
          put("createdAt", FieldValue.serverTimestamp())
        }
        docRef.set(createPayload).await()
      }
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, opType, docPath)
      Result.failure(e)
    }
  }

  suspend fun upsertHistoryEntry(entry: HistoryEntry): Result<Unit> {
    if (entry.url.isBlank()) return Result.success(Unit)
    val docId = computeHistoryDocId(entry)
    var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/watch_history/$docId"
    var opType = FirestoreOperationType.UPDATE
    return try {
      val uid = requireUserId()
      val docRef = db.collection("users").document(uid)
        .collection("watch_history").document(docId)
      docPath = docRef.path

      val safeUrl = entry.url.trim().take(1024)
      val safeTitle = entry.title.trim()
        .ifBlank { TvPreferencesRepository.extractReadableTitleFromWatchUrl(safeUrl) }
        .ifBlank { "عمل سينمائي" }
        .take(300)
      val safeSeason = entry.seasonNumber.coerceIn(0, 1000)
      val safeEpisode = entry.episodeNumber.coerceIn(0, 10000)
      val safeIsSeries = entry.isSeries || safeSeason > 0 || safeEpisode > 0

      val existing = docRef.get().await()
      val baseFields = mapOf(
        "title" to safeTitle,
        "url" to safeUrl,
        "portalId" to entry.portal.id.trim().take(64),
        "seasonNumber" to safeSeason,
        "episodeNumber" to safeEpisode,
        "series" to safeIsSeries,
        "serverName" to entry.serverName.trim().take(200),
        "serverIndex" to entry.serverIndex.coerceIn(-1, 500),
        "serverEmbedUrl" to entry.serverEmbedUrl.trim().take(1024),
        "qualityId" to entry.qualityId.trim().take(32),
        "positionMs" to entry.positionMs.coerceAtLeast(0L),
        "durationMs" to entry.durationMs.coerceAtLeast(0L),
        "timestampMs" to entry.timestamp.coerceAtLeast(0L),
        "updatedAt" to FieldValue.serverTimestamp()
      )
      if (existing.exists()) {
        opType = FirestoreOperationType.UPDATE
        docRef.update(baseFields).await()
      } else {
        opType = FirestoreOperationType.CREATE
        val createPayload = HashMap<String, Any>(baseFields).apply {
          put("userId", uid)
          put("createdAt", FieldValue.serverTimestamp())
        }
        docRef.set(createPayload).await()
      }
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, opType, docPath)
      Result.failure(e)
    }
  }

  suspend fun deleteHistoryEntry(entry: HistoryEntry): Result<Unit> {
    if (entry.url.isBlank()) return Result.success(Unit)
    val docId = computeHistoryDocId(entry)
    var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/watch_history/$docId"
    return try {
      val uid = requireUserId()
      val docRef = db.collection("users").document(uid)
        .collection("watch_history").document(docId)
      docPath = docRef.path
      docRef.delete().await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, FirestoreOperationType.DELETE, docPath)
      Result.failure(e)
    }
  }

  suspend fun clearAllHistoryRemote(): Result<Unit> {
    var colPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/watch_history"
    return try {
      val uid = requireUserId()
      val colRef = db.collection("users").document(uid).collection("watch_history")
      colPath = colRef.path
      val snapshot = colRef.get().await()
      for (doc in snapshot.documents) {
        doc.reference.delete().await()
      }
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, FirestoreOperationType.DELETE, colPath)
      Result.failure(e)
    }
  }

  suspend fun upsertPlaybackProgress(record: PlaybackProgressRecord): Result<Unit> {
    val cleanKey = record.contentKey.trim().take(256)
    if (cleanKey.isBlank()) return Result.success(Unit)
    val docId = computeStableDocId("prog:$cleanKey")
    var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/playback_progress/$docId"
    var opType = FirestoreOperationType.UPDATE
    return try {
      val uid = requireUserId()
      val docRef = db.collection("users").document(uid)
        .collection("playback_progress").document(docId)
      docPath = docRef.path

      val existing = docRef.get().await()
      val baseFields = mapOf(
        "contentKey" to cleanKey,
        "displayTitle" to record.displayTitle.trim().take(300),
        "positionMs" to record.positionMs.coerceAtLeast(0L),
        "durationMs" to record.durationMs.coerceAtLeast(0L),
        "updatedAtMs" to record.updatedAtMs.coerceAtLeast(0L),
        "updatedAt" to FieldValue.serverTimestamp()
      )
      if (existing.exists()) {
        opType = FirestoreOperationType.UPDATE
        docRef.update(baseFields).await()
      } else {
        opType = FirestoreOperationType.CREATE
        val createPayload = HashMap<String, Any>(baseFields).apply {
          put("userId", uid)
          put("createdAt", FieldValue.serverTimestamp())
        }
        docRef.set(createPayload).await()
      }
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, opType, docPath)
      Result.failure(e)
    }
  }

  suspend fun deletePlaybackProgress(contentKey: String): Result<Unit> {
    val cleanKey = contentKey.trim().take(256)
    if (cleanKey.isBlank()) return Result.success(Unit)
    val docId = computeStableDocId("prog:$cleanKey")
    var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/playback_progress/$docId"
    return try {
      val uid = requireUserId()
      val docRef = db.collection("users").document(uid)
        .collection("playback_progress").document(docId)
      docPath = docRef.path
      docRef.delete().await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, FirestoreOperationType.DELETE, docPath)
      Result.failure(e)
    }
  }

  // =========================================================================
  // FULL RESTORE & BIDIRECTIONAL RECONCILIATION
  // =========================================================================

  suspend fun restoreFromCloud(repository: TvPreferencesRepository): Result<CloudRestoreSummary> {
    val uid = try {
      requireUserId()
    } catch (e: Exception) {
      return Result.failure(e)
    }
    var currentPath = "users/$uid/sync_state/trakt_profile"
    var currentOp = FirestoreOperationType.GET
    return try {
      val userDoc = db.collection("users").document(uid)

      // 1. Trakt Profile
      currentPath = "users/$uid/sync_state/trakt_profile"
      currentOp = FirestoreOperationType.GET
      val traktSnap = userDoc.collection("sync_state").document("trakt_profile").get().await()
      val cloudTrakt = if (traktSnap.exists()) {
        traktSnap.toObject(CloudTraktProfile::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
      } else {
        null
      }
      var traktRestored = false
      if (cloudTrakt != null && cloudTrakt.traktAccessToken.isNotBlank()) {
        val localToken = repository.getTraktAccessToken()
        val localExpires = repository.getTraktTokenExpiresAtMs()
        if (localToken.isBlank() || cloudTrakt.traktTokenExpiresAtMs > localExpires || cloudTrakt.traktAccessToken != localToken) {
          repository.applyCloudRestoredTraktProfile(
            clientId = cloudTrakt.traktClientId,
            clientSecret = cloudTrakt.traktClientSecret,
            accessToken = cloudTrakt.traktAccessToken,
            refreshToken = cloudTrakt.traktRefreshToken,
            expiresAtMs = cloudTrakt.traktTokenExpiresAtMs,
            username = cloudTrakt.traktUsername
          )
          traktRestored = true
        }
      }

      // 2. App Settings & Watched Episodes
      currentPath = "users/$uid/sync_state/app_settings"
      currentOp = FirestoreOperationType.GET
      val settingsSnap = userDoc.collection("sync_state").document("app_settings").get().await()
      val cloudSettings = if (settingsSnap.exists()) {
        settingsSnap.toObject(CloudAppSettings::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
      } else {
        null
      }
      var settingsRestored = false
      if (cloudSettings != null) {
        repository.applyCloudRestoredSettings(
          showBrowserTab = cloudSettings.showBrowserTab,
          showTraktTab = cloudSettings.showTraktTab,
          showMatchesTab = cloudSettings.showMatchesTab,
          cloudWatchedEpisodes = cloudSettings.watchedEpisodes
        )
        settingsRestored = true
      }

      // 3. Watch History
      currentPath = "users/$uid/watch_history"
      currentOp = FirestoreOperationType.LIST
      val historySnap = userDoc.collection("watch_history")
        .orderBy("timestampMs", Query.Direction.DESCENDING)
        .limit(40)
        .get()
        .await()
      val cloudHistory = historySnap.toObjects(
        CloudWatchHistoryEntry::class.java,
        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
      ).mapNotNull { dto ->
        val safeUrl = dto.url.trim()
        if (safeUrl.isBlank()) return@mapNotNull null
        HistoryEntry(
          id = dto.id.ifBlank { computeStableDocId(safeUrl) },
          title = dto.title.trim().ifBlank { "عمل سينمائي" },
          url = safeUrl,
          portal = StreamingPortal.fromId(dto.portalId),
          timestamp = dto.timestampMs,
          seasonNumber = dto.seasonNumber,
          episodeNumber = dto.episodeNumber,
          isSeries = dto.isSeries,
          serverName = dto.serverName,
          serverIndex = dto.serverIndex,
          serverEmbedUrl = dto.serverEmbedUrl,
          qualityId = dto.qualityId,
          positionMs = dto.positionMs,
          durationMs = dto.durationMs
        )
      }
      val addedHistoryCount = if (cloudHistory.isNotEmpty()) {
        repository.mergeCloudRestoredHistory(cloudHistory)
      } else {
        0
      }

      // 4. Playback Progress
      currentPath = "users/$uid/playback_progress"
      currentOp = FirestoreOperationType.LIST
      val progressSnap = userDoc.collection("playback_progress")
        .orderBy("updatedAtMs", Query.Direction.DESCENDING)
        .limit(120)
        .get()
        .await()
      val cloudProgress = progressSnap.toObjects(
        CloudPlaybackProgress::class.java,
        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
      ).mapNotNull { dto ->
        if (dto.contentKey.isBlank()) return@mapNotNull null
        PlaybackProgressRecord(
          contentKey = dto.contentKey,
          displayTitle = dto.displayTitle,
          positionMs = dto.positionMs,
          durationMs = dto.durationMs,
          updatedAtMs = dto.updatedAtMs
        )
      }
      val updatedProgressCount = if (cloudProgress.isNotEmpty()) {
        repository.mergeCloudRestoredPlaybackProgress(cloudProgress)
      } else {
        0
      }

      val hadCloudData = traktSnap.exists() || settingsSnap.exists() ||
        cloudHistory.isNotEmpty() || cloudProgress.isNotEmpty()

      // Seed cloud immediately if cloud was empty/partial while local device already has data
      if (cloudTrakt == null && repository.isTraktConnected()) {
        syncTraktProfile(
          clientId = repository.getTraktClientId(),
          clientSecret = repository.getTraktClientSecret(),
          accessToken = repository.getTraktAccessToken(),
          refreshToken = repository.getTraktRefreshToken(),
          expiresAtMs = repository.getTraktTokenExpiresAtMs(),
          username = repository.getTraktUsername()
        )
      }
      if (cloudSettings == null) {
        syncAppSettings(
          showBrowserTab = repository.isBrowserTabVisible(),
          showTraktTab = repository.isTraktTabVisible(),
          showMatchesTab = repository.isMatchesTabVisible(),
          watchedEpisodes = repository.watchedEpisodesFlow.value
        )
      }
      if (cloudHistory.isEmpty() && repository.historyFlow.value.isNotEmpty()) {
        for (entry in repository.historyFlow.value.take(25)) {
          upsertHistoryEntry(entry)
        }
      }
      if (cloudProgress.isEmpty()) {
        val localProgress = repository.getAllPlaybackProgressSnapshot().values
          .sortedByDescending { it.updatedAtMs }
          .take(40)
        for (rec in localProgress) {
          upsertPlaybackProgress(rec)
        }
      }

      Result.success(
        CloudRestoreSummary(
          traktRestored = traktRestored,
          settingsRestored = settingsRestored,
          historyRestoredCount = addedHistoryCount,
          progressRestoredCount = updatedProgressCount,
          cloudHadData = hadCloudData
        )
      )
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, currentOp, currentPath)
      Result.failure(e)
    }
  }

  companion object {
    private const val TAG_AUTH = "Auth"
    private const val TAG_FIRESTORE_ERR = "FirestoreError"

    fun computeHistoryDocId(entry: HistoryEntry): String {
      val cleanTitle = SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix(entry.title)
        .ifBlank { entry.title }
      val normalized = TvPreferencesRepository.buildNormalizedContentKey(
        rawTitle = cleanTitle,
        seasonNumber = null,
        episodeNumber = null,
        isSeries = false
      )
      val stableInput = if (normalized.isNotBlank()) {
        val kind = if (entry.isSeries || entry.seasonNumber > 0 || entry.episodeNumber > 0) "s" else "m"
        "hist:$kind:$normalized"
      } else {
        "hist:url:${entry.url.trim().lowercase()}"
      }
      return computeStableDocId(stableInput)
    }

    fun computeStableDocId(rawKey: String): String {
      val clean = rawKey.trim().lowercase()
      val digest = MessageDigest.getInstance("SHA-256").digest(clean.toByteArray(Charsets.UTF_8))
      val sb = StringBuilder(40)
      for (i in 0 until minOf(20, digest.size)) {
        val b = digest[i].toInt() and 0xFF
        sb.append(Character.forDigit(b ushr 4, 16))
        sb.append(Character.forDigit(b and 0x0F, 16))
      }
      return sb.toString()
    }
  }
}
