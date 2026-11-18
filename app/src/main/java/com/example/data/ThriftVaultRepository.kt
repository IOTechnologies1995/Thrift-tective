package com.example.data

import android.content.Context
import android.graphics.Bitmap
import com.example.R
import com.example.model.FindStatus
import com.example.model.ItemCondition
import com.example.model.ResellChannel
import com.example.model.ThriftFind
import com.example.util.ImageUtils
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

class ThriftVaultRepository(
    private val db: FirebaseFirestore,
    private val appContext: Context,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        db = FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        ),
        appContext = context.applicationContext
    )

    private fun requireUserId(): String {
        return auth.currentUser?.uid
            ?: throw IllegalStateException("Please sign in with Google to access your Vault.")
    }

    fun observeFinds(userId: String): Flow<List<ThriftFind>> = flow {
        require(userId.isNotBlank()) { "User ID must not be blank." }
        val path = "users/$userId/finds"
        emitAll(
            db.collection("users")
                .document(userId)
                .collection("finds")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        ThriftFind::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == userId) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun saveFind(
        userId: String,
        find: ThriftFind,
        localBitmap: Bitmap? = null
    ): Result<String> {
        var docPath = "users/$userId/finds"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user changed; refusing cross-user write." }
            val docRef = db.collection("users").document(uid).collection("finds").document()
            docPath = docRef.path
            val payload = find.toCreateMap(uid)
            docRef.set(payload).await()
            if (localBitmap != null) {
                withContext(Dispatchers.IO) {
                    ImageUtils.saveFindThumbnail(appContext, docRef.id, localBitmap)
                }
            }
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateResellPlan(
        userId: String,
        findId: String,
        condition: ItemCondition,
        channel: ResellChannel,
        recommendedAskPrice: Double,
        purchaseCost: Double
    ): Result<Unit> {
        val docPath = "users/$userId/finds/$findId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user changed; refusing cross-user write." }
            require(findId.isNotBlank()) { "Find ID must not be blank." }
            db.collection("users").document(uid).collection("finds").document(findId)
                .update(
                    mapOf(
                        "condition" to condition.name,
                        "resellChannel" to channel.name,
                        "recommendedAskPrice" to recommendedAskPrice.coerceIn(0.0, 1_000_000.0),
                        "purchaseCost" to purchaseCost.coerceIn(0.0, 1_000_000.0),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateStatus(
        userId: String,
        findId: String,
        status: FindStatus
    ): Result<Unit> {
        val docPath = "users/$userId/finds/$findId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user changed; refusing cross-user write." }
            require(findId.isNotBlank()) { "Find ID must not be blank." }
            db.collection("users").document(uid).collection("finds").document(findId)
                .update(
                    mapOf(
                        "status" to status.name,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateNotes(
        userId: String,
        findId: String,
        notes: String
    ): Result<Unit> {
        val docPath = "users/$userId/finds/$findId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user changed; refusing cross-user write." }
            require(findId.isNotBlank()) { "Find ID must not be blank." }
            db.collection("users").document(uid).collection("finds").document(findId)
                .update(
                    mapOf(
                        "notes" to notes.trim().take(500),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteFind(userId: String, findId: String): Result<Unit> {
        val docPath = "users/$userId/finds/$findId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user changed; refusing cross-user write." }
            require(findId.isNotBlank()) { "Find ID must not be blank." }
            db.collection("users").document(uid).collection("finds").document(findId)
                .delete()
                .await()
            withContext(Dispatchers.IO) {
                ImageUtils.deleteFindThumbnail(appContext, findId)
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }
}
