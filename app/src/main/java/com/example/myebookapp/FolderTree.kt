package com.example.myebookapp

/**
 * Pure helpers for matching stored document URIs against a folder tree. The
 * storage provider's document ID is usually a path ("primary:Books/Sub/a.epub")
 * but opaque IDs also exist, so a removal keeps the IDs it actually walked from
 * the tree as well as checking the path form.
 */
internal object FolderTree {
    fun identity(authority: String?, documentId: String?): String? {
        if (authority.isNullOrBlank() || documentId.isNullOrBlank()) return null
        return "$authority|$documentId"
    }

    fun isInside(rootId: String, candidateId: String): Boolean {
        if (rootId.isBlank() || candidateId.isBlank()) return false
        if (candidateId == rootId) return true
        if (rootId.contains(':') && candidateId.contains(':')) {
            val rootAuthority = rootId.substringBefore(':')
            val candidateAuthority = candidateId.substringBefore(':')
            if (rootAuthority != candidateAuthority) return false
            val rootPath = rootId.substringAfter(':').trimEnd('/')
            val candidatePath = candidateId.substringAfter(':')
            if (rootPath.isEmpty()) return true
            return candidatePath == rootPath || candidatePath.startsWith("$rootPath/")
        }
        return candidateId.startsWith(rootId.trimEnd('/') + "/")
    }
}
