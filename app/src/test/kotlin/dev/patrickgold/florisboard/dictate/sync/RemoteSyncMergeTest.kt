package dev.patrickgold.florisboard.dictate.sync

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe

class RemoteSyncMergeTest : FunSpec({
    context("RemoteSyncMerge.merge") {
        test("adds non-conflicting replacements from both sides") {
            val base = SyncState()
            val local = SyncState(replacements = listOf(SyncReplacement("foo", "bar")))
            val remote = SyncState(replacements = listOf(SyncReplacement("baz", "qux")))

            val res = RemoteSyncMerge.merge(base, local, remote)
            res.conflicts.shouldBeEmpty()
            res.localChanged shouldBe true
            res.remoteChanged shouldBe true
            res.merged.replacements.map { it.from } shouldContainExactly listOf("baz", "foo")
        }

        test("propagates remote deletion when local matches base") {
            val r = SyncReplacement("old", "new")
            val base = SyncState(replacements = listOf(r))
            val local = SyncState(replacements = listOf(r))
            val remote = SyncState()

            val res = RemoteSyncMerge.merge(base, local, remote)
            res.conflicts.shouldBeEmpty()
            res.merged.replacements.shouldBeEmpty()
            res.localChanged shouldBe true
            res.remoteChanged shouldBe false
        }

        test("leaves conflicting replacement untouched on both sides") {
            val b = SyncReplacement("term", "baseVal")
            val l = SyncReplacement("term", "localVal")
            val r = SyncReplacement("term", "remoteVal")
            val base = SyncState(replacements = listOf(b))
            val local = SyncState(replacements = listOf(l))
            val remote = SyncState(replacements = listOf(r))

            val res = RemoteSyncMerge.merge(base, local, remote)
            res.conflicts shouldHaveSize 1
            res.conflicts.first().key shouldBe "term"
            res.merged.replacements shouldContainExactly listOf(l)
            res.nextBase.replacements shouldContainExactly listOf(b)
            val upload = RemoteSyncMerge.buildRemoteUploadState(base, local, remote, "t", "DIK")
            upload.replacements shouldContainExactly listOf(r)
        }

        test("merges prompts case-insensitively by name") {
            val p = SyncPrompt("Diktat glätten", "Korrigiere den Text.")
            val res = RemoteSyncMerge.merge(SyncState(), SyncState(prompts = listOf(p)), SyncState())
            res.conflicts.shouldBeEmpty()
            res.merged.prompts shouldContainExactly listOf(p)
            res.remoteChanged shouldBe true
        }
    }
})
