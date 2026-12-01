package com.infinifolder.ops

import android.net.Uri
import com.infinifolder.model.ProviderResult
import com.infinifolder.model.ResourceEntry
import com.infinifolder.model.ResourceRef
import com.infinifolder.storage.StorageProvider
import com.infinifolder.storage.StorageSafety
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList

/** Shared filesystem association rules for `.icon.<filename>.<format>` and legacy `.icon-<filename>.<format>`. */
object AssociatedIconResources {
    data class Group(val owner: ResourceEntry, val overrides: List<ResourceEntry>)

    fun isOverrideResource(name: String): Boolean =
        name.startsWith(".icon.", ignoreCase = true) || name.startsWith(".icon-", ignoreCase = true)

    fun matches(overrideName: String, targetName: String): Boolean {
        if (targetName.isEmpty()) return false
        val prefixes = listOf(".icon.$targetName.", ".icon-$targetName.")
        return prefixes.any { overrideName.startsWith(it) && overrideName.length > it.length }
    }

    fun renamed(overrideName: String, oldTargetName: String, newTargetName: String): String? {
        if (!matches(overrideName, oldTargetName)) return null
        val prefix = listOf(".icon.$oldTargetName.", ".icon-$oldTargetName.")
            .first { overrideName.startsWith(it) }
        return prefix.substringBefore(oldTargetName) + newTargetName + overrideName.substring(prefix.length)
    }

    /** Deterministic groups for a listing already obtained by the caller. */
    fun groups(entries: List<ResourceEntry>): Map<ResourceRef, Group> {
        val owners = entries.filterNot { isOverrideResource(it.metadata.name) || it.metadata.isSymbolicLink }
        val result = linkedMapOf<ResourceRef, Group>()
        for (owner in owners) {
            val overrides = entries.asSequence()
                .filter { !it.metadata.isDirectory && matches(it.metadata.name, owner.metadata.name) }
                .sortedWith(compareBy<ResourceEntry> { it.metadata.name.lowercase(java.util.Locale.ROOT) }
                    .thenBy { it.metadata.name })
                .toList()
            if (overrides.isNotEmpty()) result[owner.ref] = Group(owner, overrides)
        }
        return result
    }

    /** Reads one parent listing per selected parent so standalone operations discover all formats. */
    fun discover(provider: StorageProvider, owners: List<ResourceEntry>): Map<ResourceRef, Group> {
        val result = linkedMapOf<ResourceRef, Group>()
        val byParent = linkedMapOf<ResourceRef, MutableList<ResourceEntry>>()
        for (owner in owners.filterNot { isOverrideResource(it.metadata.name) || it.ref.providerId == "apps" }) {
            val parent = when (val result = provider.parent(owner.ref)) {
                is ProviderResult.Success -> result.value ?: continue
                is ProviderResult.Failure -> throw IOException("Cannot inspect associated icon overrides for ${owner.metadata.name}: ${result.message}", result.cause)
                is ProviderResult.Unsupported -> throw IOException("Cannot inspect associated icon overrides for ${owner.metadata.name}: parent lookup is unsupported")
            }
            byParent.getOrPut(parent, ::mutableListOf).add(owner)
        }
        for ((parent, parentOwners) in byParent) {
            val children = StorageSafety.complete(provider.list(parent))
            val grouped = groups(children)
            for (owner in parentOwners) grouped[owner.ref]?.let { result[owner.ref] = it }
        }
        return result
    }

    /** Rename the original and every associated override as one compensating operation. */
    fun rename(provider: StorageProvider, entry: ResourceEntry, newName: String): ProviderResult<ResourceEntry> {
        val changedUris = linkedSetOf<Uri>()
        return try {
        val group = discover(provider, listOf(entry))[entry.ref]
        if (group == null) return provider.rename(entry.ref, newName).also { result ->
            if (result is ProviderResult.Success) {
                changedUris += entry.uri
                changedUris += result.value.uri
                StorageMutationEvents.publish(changedUris)
            }
        }
        val parent = (provider.parent(entry.ref) as? ProviderResult.Success)?.value
            ?: throw IOException("Cannot establish the parent for ${entry.metadata.name}")
        val children = StorageSafety.complete(provider.list(parent))
        val occupied = children.map { it.metadata.name }.toSet()
        val renames = group.overrides.map { icon ->
            val target = renamed(icon.metadata.name, entry.metadata.name, newName)
                ?: throw IOException("Invalid associated icon name ${icon.metadata.name}")
            if (target != icon.metadata.name && target in occupied && group.overrides.none { it.metadata.name == target })
                throw IOException("Cannot rename ${entry.metadata.name}: associated icon destination $target already exists")
            icon to target
        }
        val completed = mutableListOf<Pair<ResourceEntry, String>>()
        fun rollback(): List<String> = completed.asReversed().mapNotNull { (icon, oldName) ->
            val moved = (provider.stat(icon.ref) as? ProviderResult.Success)?.value ?: icon
            when (val result = provider.rename(moved.ref, oldName)) {
                is ProviderResult.Success -> null
                is ProviderResult.Failure -> "${icon.metadata.name} (${result.message})"
                is ProviderResult.Unsupported -> "${icon.metadata.name} (rename unsupported)"
            }
        }
        for ((icon, target) in renames) {
            if (target == icon.metadata.name) continue
            when (val result = provider.rename(icon.ref, target)) {
                is ProviderResult.Success -> {
                    completed += icon.copy(ref = result.value.ref, uri = result.value.uri) to icon.metadata.name
                    changedUris += icon.uri
                    changedUris += result.value.uri
                    if (result.value.metadata.name != target) {
                        val failures = rollback()
                        throw IOException("Storage changed the associated icon name to ${result.value.metadata.name}" +
                            if (failures.isEmpty()) "; associated icon changes were rolled back"
                            else "; icon rollback failed for ${failures.joinToString()}")
                    }
                }
                is ProviderResult.Failure -> {
                    val failures = rollback()
                    throw IOException("Could not rename associated icon ${icon.metadata.name}: ${result.message}" +
                        if (failures.isEmpty()) "; changes were rolled back" else "; rollback failed for ${failures.joinToString()}", result.cause)
                }
                is ProviderResult.Unsupported -> {
                    val failures = rollback()
                    throw IOException("Could not rename associated icon ${icon.metadata.name}: rename is unsupported" +
                        if (failures.isEmpty()) "; changes were rolled back" else "; rollback failed for ${failures.joinToString()}")
                }
            }
        }
        val renamedOwner = when (val result = provider.rename(entry.ref, newName)) {
            is ProviderResult.Success -> result.value
            is ProviderResult.Failure -> {
                val failures = rollback()
                throw IOException("Could not rename ${entry.metadata.name}: ${result.message}" +
                    if (failures.isEmpty()) "; associated icons were restored" else "; icon rollback failed for ${failures.joinToString()}", result.cause)
            }
            is ProviderResult.Unsupported -> {
                val failures = rollback()
                throw IOException("Rename is unsupported for ${entry.metadata.name}" +
                    if (failures.isEmpty()) "; associated icons were restored" else "; icon rollback failed for ${failures.joinToString()}")
            }
        }
        changedUris += entry.uri
        changedUris += renamedOwner.uri
        if (renamedOwner.metadata.name != newName) {
            val ownerRollback = provider.rename(renamedOwner.ref, entry.metadata.name)
            val iconRollback = rollback()
            val ownerRestored = ownerRollback is ProviderResult.Success &&
                ownerRollback.value.metadata.name == entry.metadata.name
            val failures = buildList {
                if (!ownerRestored) add("owner at ${renamedOwner.uri}")
                addAll(iconRollback)
            }
            throw IOException("Storage changed the requested owner name to ${renamedOwner.metadata.name}" +
                if (failures.isEmpty()) "; associated icon changes were rolled back"
                else "; rollback failed for ${failures.joinToString()}")
        }
        StorageMutationEvents.publish(changedUris)
        ProviderResult.Success(renamedOwner)
        } catch (error: Exception) {
            StorageMutationEvents.publish(changedUris)
            ProviderResult.Failure(error.message ?: "Could not rename associated icon resources", error)
        }
    }
}

/** Cross-library mutation notifications keep shared icon caches coherent without a UI dependency in Core. */
object StorageMutationEvents {
    data class Change(val resources: Set<Uri>, val directories: Set<Uri>)
    private val listeners = CopyOnWriteArrayList<(Change) -> Unit>()
    fun addListener(listener: (Change) -> Unit): AutoCloseable {
        listeners += listener
        return AutoCloseable { listeners -= listener }
    }
    fun publish(uris: Collection<Uri>) = publish(uris, emptyList())
    fun publish(uris: Collection<Uri>, directories: Collection<Uri>) {
        val changed = Change(
            uris.filterNot { it == Uri.EMPTY }.toSet(),
            directories.filterNot { it == Uri.EMPTY }.toSet(),
        )
        if (changed.resources.isEmpty() && changed.directories.isEmpty()) return
        listeners.forEach { listener -> runCatching { listener(changed) } }
    }
}
