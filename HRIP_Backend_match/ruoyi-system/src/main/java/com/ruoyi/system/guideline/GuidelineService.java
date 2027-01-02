package com.ruoyi.system.guideline;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import javax.annotation.PreDestroy;
import org.springframework.stereotype.Service;

/**
 * Volatile, process-local guideline collection (per Spring singleton instance).
 * Lifecycle boundaries: pure in-memory LinkedHashMap with NO disk, database or blockchain persistence;
 * every imported document, version grouping, enabled/disabled state and duplicate/version history is lost
 * when the Spring context or JVM restarts, and multiple application instances never share it.
 * Accepts JSON text only: no TXT/DOCX/PDF binary parsing, no file storage or public download URL,
 * no import timestamp and no chapter/page metadata. Not a clinical decision system.
 */
@Service
public class GuidelineService {
    private static final int MAX_QUOTE_LENGTH = 4000;
    private static final int MAX_ANSWER_LENGTH = 8000;
    public enum Status { SUCCESS, NO_EVIDENCE, MODEL_UNAVAILABLE, INVALID_CITATION, OUTBOUND_DISABLED, OVERLOADED }

    public static class Document {
        public final String id, title, source, version, content;
        public final boolean enabled;
        public final List<Fragment> fragments;
        Document(String id, String title, String source, String version, String content, boolean enabled) {
            this.id = id; this.title = title; this.source = source; this.version = version;
            this.content = content; this.enabled = enabled;
            // Chunking rule: content is trimmed once above; split ONLY on blank lines (newline + optional whitespace + newline).
            // Single newlines inside a paragraph stay in the fragment; kept segments are NOT individually trimmed;
            // whitespace-only segments are skipped, so paragraph-1..N IDs are contiguous but unique only within this document.
            List<Fragment> parts = new ArrayList<>();
            for (String paragraph : content.split("\\r?\\n\\s*\\r?\\n")) {
                if (!paragraph.trim().isEmpty()) parts.add(new Fragment("paragraph-" + (parts.size() + 1), paragraph));
            }
            this.fragments = Collections.unmodifiableList(parts);
        }
        Document(Document document, List<Fragment> fragments) {
            this.id = document.id; this.title = document.title; this.source = document.source;
            this.version = document.version; this.content = fragments.stream().map(fragment -> fragment.text).collect(Collectors.joining("\n\n")); this.enabled = document.enabled;
            this.fragments = Collections.unmodifiableList(new ArrayList<>(fragments));
        }
    }
    public static class Fragment {
        public final String id, text;
        Fragment(String id, String text) { this.id = id; this.text = text; }
    }
    public static class Citation {
        public final String documentId, quote, title, version, fragmentId, exactText;
        public Citation(String documentId, String quote) { this(documentId, null, null, null, quote); }
        public Citation(String documentId, String title, String version, String fragmentId, String exactText) {
            this.documentId = documentId; this.title = title; this.version = version;
            this.fragmentId = fragmentId; this.exactText = exactText; this.quote = exactText;
        }
    }
    public static class Answer {
        public final Status status;
        public final String answer;
        public final List<Citation> citations;
        public final boolean demo;
        public Answer(Status status, String answer, List<Citation> citations, boolean demo) {
            this.status = status; this.answer = answer; this.citations = citations; this.demo = demo;
        }
    }
    public interface Model { Answer generate(String question, List<Document> evidence); }

    private final Map<String, Document> documents = new LinkedHashMap<>();
    private final Map<String, Long> documentRevisions = new LinkedHashMap<>();
    private final Object presetEvidenceMonitor = new Object();
    private final java.util.Set<String> disabledPresetEvidenceIds = new java.util.HashSet<>();
    private final Map<String, Integer> presetEvidenceRevisions = new LinkedHashMap<>();

    public static final int DEFAULT_MAX_PRESET_CONCURRENCY = 4;
    public static final int DEFAULT_MAX_PRESET_QUEUE = 8;
    public static final long DEFAULT_PRESET_TOTAL_TIMEOUT_MS = 5000L;

    private final int maxPresetConcurrency;
    private final long totalPresetTimeoutMillis;
    private final ThreadPoolExecutor presetExecutor;
    private final AtomicInteger activePresetModelCalls = new AtomicInteger();

    public GuidelineService() {
        this(DEFAULT_MAX_PRESET_CONCURRENCY, DEFAULT_MAX_PRESET_QUEUE, DEFAULT_PRESET_TOTAL_TIMEOUT_MS);
    }

    /** Bounded concurrency + bounded queue + total timeout (covers queue wait and model execution). */
    public GuidelineService(int maxPresetConcurrency, int maxPresetQueue, long totalPresetTimeoutMillis) {
        if (maxPresetConcurrency < 1 || maxPresetConcurrency > 64 || maxPresetQueue < 0 || maxPresetQueue > 10000
                || totalPresetTimeoutMillis < 50 || totalPresetTimeoutMillis > 120000) {
            throw new IllegalArgumentException("invalid preset concurrency/queue/timeout limits");
        }
        this.maxPresetConcurrency = maxPresetConcurrency;
        this.totalPresetTimeoutMillis = totalPresetTimeoutMillis;
        BlockingQueue<Runnable> queue = maxPresetQueue == 0
                ? new SynchronousQueue<>() : new ArrayBlockingQueue<>(maxPresetQueue);
        ThreadPoolExecutor pool = new ThreadPoolExecutor(maxPresetConcurrency, maxPresetConcurrency,
                30L, TimeUnit.SECONDS, queue,
                r -> { Thread t = new Thread(r, "guideline-preset-model"); t.setDaemon(true); return t; },
                new ThreadPoolExecutor.AbortPolicy());
        pool.allowCoreThreadTimeOut(true);
        this.presetExecutor = pool;
        for (GuidelinePresetCase preset : PresetCaseCatalog.list()) {
            for (Document doc : preset.evidence) {
                presetEvidenceRevisions.put(doc.id, 0);
            }
        }
    }

    public int maxPresetConcurrency() { return maxPresetConcurrency; }
    public int maxPresetQueueSize() { return presetExecutor.getQueue().remainingCapacity() + presetExecutor.getQueue().size(); }
    public long totalPresetTimeoutMillis() { return totalPresetTimeoutMillis; }
    public int activePresetModelCalls() { return activePresetModelCalls.get(); }
    public int queuedPresetModelCalls() { return presetExecutor.getQueue().size(); }

    @PreDestroy
    public void shutdownPresetExecutor() {
        presetExecutor.shutdownNow();
    }

    /**
     * Imports a text version (atomic all-or-nothing). Capacity 100 counts DISABLED documents too.
     * Identity group is (trimmed title, trimmed source), case-sensitive; version is an opaque trimmed string, not semver.
     * Duplicate version is rejected across enabled AND disabled rows before any mutation; a new version is enabled
     * and auto-disables enabled siblings in the same group. Failed imports never disable existing versions.
     */
    public Document add(String title, String source, String version, String content) {
        require(title, "title"); require(source, "source"); require(version, "version"); require(content, "content");
        synchronized (documents) {
            if (documents.size() >= 100 || title.length() > 200 || source.length() > 200 || version.length() > 100 || content.length() > 100000)
                throw new IllegalArgumentException("Guideline collection or field limit exceeded");
            Document document = new Document(UUID.randomUUID().toString(), title.trim(), source.trim(), version.trim(), content.trim(), true);
            for (Document existing : documents.values()) {
                if (existing.title.equals(document.title) && existing.source.equals(document.source) && existing.version.equals(document.version))
                    throw new IllegalArgumentException("Guideline version already exists");
            }
            disableSiblingVersions(document);
            documents.put(document.id, document);
            documentRevisions.put(document.id, 0L);
            return document;
        }
    }

    public boolean disable(String id) {
        synchronized (documents) {
            Document d = documents.get(id);
            if (d == null) return false;
            documents.put(id, new Document(d.id, d.title, d.source, d.version, d.content, false));
            documentRevisions.put(id, documentRevisions.get(id) + 1);
            return true;
        }
    }

    /** Enables one version and mutually-exclusively disables other enabled versions of the same title+source group. */
    public boolean enable(String id) {
        synchronized (documents) {
            Document document = documents.get(id);
            if (document == null) return false;
            disableSiblingVersions(document);
            documents.put(id, new Document(document.id, document.title, document.source, document.version, document.content, true));
            documentRevisions.put(id, documentRevisions.get(id) + 1);
            return true;
        }
    }

    private void disableSiblingVersions(Document document) {
        for (Map.Entry<String, Document> entry : documents.entrySet()) {
            Document existing = entry.getValue();
            if (existing.enabled && existing.title.equals(document.title) && existing.source.equals(document.source)) {
                entry.setValue(new Document(existing.id, existing.title, existing.source, existing.version, existing.content, false));
                documentRevisions.put(existing.id, documentRevisions.get(existing.id) + 1);
            }
        }
    }

    public List<Document> list() {
        synchronized (documents) { return new ArrayList<>(documents.values()); }
    }

    /** Disables a preset evidence document at runtime without altering its immutable text snapshot. */
    public boolean disablePresetEvidence(String documentId) {
        if (documentId == null) return false;
        synchronized (presetEvidenceMonitor) {
            if (!presetEvidenceRevisions.containsKey(documentId)) return false;
            disabledPresetEvidenceIds.add(documentId);
            presetEvidenceRevisions.put(documentId, presetEvidenceRevisions.get(documentId) + 1);
            return true;
        }
    }

    public List<Document> listPresetEvidence() {
        List<Document> out = new ArrayList<>();
        synchronized (presetEvidenceMonitor) {
            for (GuidelinePresetCase preset : PresetCaseCatalog.list()) {
                for (Document doc : preset.evidence) {
                    out.add(new Document(doc.id, doc.title, doc.source, doc.version, doc.content, !disabledPresetEvidenceIds.contains(doc.id)));
                }
            }
        }
        return out;
    }

    public Answer ask(String question, boolean demo) {
        return ask(question, demo ? (q, evidence) -> {
            String prefix = "演示替身，仅展示匹配原文；检索匹配不证明医学充分性，不构成医疗建议：";
            List<Citation> citations = new ArrayList<>();
            List<String> texts = new ArrayList<>();
            int length = prefix.length();
            outer: for (Document d : evidence) {
                for (Fragment fragment : d.fragments) {
                    if (citations.size() >= GuidelineRetriever.MAX_PICKED) break outer;
                    String quote = fragment.text.length() <= MAX_QUOTE_LENGTH ? fragment.text : fragment.text.substring(0, MAX_QUOTE_LENGTH);
                    int added = quote.length() + (texts.isEmpty() ? 0 : 2);
                    if (length + added > MAX_ANSWER_LENGTH - 100) continue;
                    citations.add(new Citation(d.id, d.title, d.version, fragment.id, quote));
                    texts.add(quote);
                    length += added;
                }
            }
            return new Answer(Status.SUCCESS, prefix + String.join("\n\n", texts), citations, true);
        } : null, demo);
    }

    /**
     * Scores immutable enabled document snapshots outside the lock, builds evidence snapshot and calls model outside the
     * lock, then re-verifies enabled/version before returning. General QA retrieves locally via bilingual term expansion +
     * BM25 (GuidelineRetriever); each citation must supply a non-null fragmentId matching a fragment retrieved this turn
     * and its quote must be a verbatim substring (length 1..4000) of that exact fragment from an enabled,
     * title/version-matching document. Cross-language citations therefore do not need to contain
     * the literal question text. Preset QA (askPreset) is unchanged.
     */
    public Answer ask(String question, Model model, boolean demo) {
        require(question, "question");
        if (question.length() > 500) throw new IllegalArgumentException("question limit exceeded");
        Map<String, Long> snapshotRevisions = new LinkedHashMap<>();
        List<Document> enabled = new ArrayList<>();
        synchronized (documents) {
            for (Document d : documents.values()) {
                if (d.enabled) {
                    enabled.add(d);
                    snapshotRevisions.put(d.id, documentRevisions.get(d.id));
                }
            }
        }
        Map<String, Document> docById = new LinkedHashMap<>();
        Map<String, List<Fragment>> fragmentsByDoc = new LinkedHashMap<>();
        for (GuidelineRetriever.Match match : GuidelineRetriever.rank(question, enabled)) {
            docById.putIfAbsent(match.document.id, match.document);
            fragmentsByDoc.computeIfAbsent(match.document.id, k -> new ArrayList<>()).add(match.fragment);
        }
        List<Document> evidence = new ArrayList<>();
        Map<String, Long> revisions = new LinkedHashMap<>();
        synchronized (documents) {
            for (Map.Entry<String, List<Fragment>> entry : fragmentsByDoc.entrySet()) {
                Document matched = docById.get(entry.getKey());
                Document current = documents.get(matched.id);
                if (current != matched || !current.enabled
                        || !documentRevisions.get(current.id).equals(snapshotRevisions.get(current.id))) continue;
                evidence.add(new Document(matched, entry.getValue()));
                revisions.put(current.id, snapshotRevisions.get(current.id));
            }
        }
        if (evidence.isEmpty()) return result(Status.NO_EVIDENCE, demo);
        if (model == null) return result(Status.MODEL_UNAVAILABLE, demo);
        Answer generated;
        try { generated = model.generate(question, Collections.unmodifiableList(evidence)); }
        catch (RuntimeException ex) { return result(Status.MODEL_UNAVAILABLE, demo); }
        if (generated == null || generated.status != Status.SUCCESS || generated.answer == null || generated.answer.trim().isEmpty()
                || generated.answer.length() > MAX_ANSWER_LENGTH || generated.citations == null || generated.citations.isEmpty()
                || generated.citations.size() > 20) return result(Status.INVALID_CITATION, demo);
        List<Citation> verified = new ArrayList<>();
        synchronized (documents) {
            for (Document d : evidence) {
                if (!isCurrentUnchanged(d, revisions)) return result(Status.INVALID_CITATION, demo);
            }
            for (Citation citation : generated.citations) {
                if (citation == null || citation.documentId == null || citation.fragmentId == null
                        || citation.quote == null || citation.quote.trim().isEmpty() || citation.quote.length() > MAX_QUOTE_LENGTH) {
                    return result(Status.INVALID_CITATION, demo);
                }
                Citation valid = null;
                for (Document d : evidence) {
                    if (!d.id.equals(citation.documentId) || !isCurrentUnchanged(d, revisions)) continue;
                    Document current = documents.get(d.id);
                    if (!current.version.equals(d.version) || !current.title.equals(d.title)
                            || (citation.title != null && !d.title.equals(citation.title))
                            || (citation.version != null && !d.version.equals(citation.version))) continue;
                    for (Fragment fragment : d.fragments) {
                        if (fragment.id.equals(citation.fragmentId) && fragment.text.contains(citation.quote)) {
                            valid = new Citation(d.id, d.title, d.version, fragment.id, citation.quote);
                            break;
                        }
                    }
                    break;
                }
                if (valid == null) return result(Status.INVALID_CITATION, demo);
                verified.add(valid);
            }
        }
        return new Answer(Status.SUCCESS, demo ? generated.answer : "仅验证引用出自检索原文片段，不证明医学充分性；不构成医疗建议。\n" + generated.answer, verified, demo);
    }

    /** Preset snapshot under lock, model outside lock, enabled/version/revision recheck before returning SUCCESS. */
    public Answer askPreset(String caseId, PresetModelClient client) {
        GuidelinePresetCase preset = PresetCaseCatalog.find(caseId);
        if (preset == null) throw new IllegalArgumentException("unknown preset case");
        Map<String, String> expectedVersions = new LinkedHashMap<>();
        Map<String, Integer> expectedRevisions = new LinkedHashMap<>();
        synchronized (presetEvidenceMonitor) {
            for (Document doc : preset.evidence) {
                if (disabledPresetEvidenceIds.contains(doc.id)) return result(Status.NO_EVIDENCE, false);
                expectedVersions.put(doc.id, doc.version);
                expectedRevisions.put(doc.id, presetEvidenceRevisions.get(doc.id));
            }
        }
        if (client == null) return result(Status.OUTBOUND_DISABLED, false);
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(totalPresetTimeoutMillis);
        final Answer[] holder = new Answer[1];
        Future<?> future;
        try {
            future = presetExecutor.submit(() -> {
                activePresetModelCalls.incrementAndGet();
                try { holder[0] = client.generate(preset); }
                finally { activePresetModelCalls.decrementAndGet(); }
            });
        } catch (java.util.concurrent.RejectedExecutionException ex) {
            return result(Status.OVERLOADED, false);
        }
        Answer generated;
        try {
            long remainingNanos = deadline - System.nanoTime();
            if (remainingNanos <= 0) throw new TimeoutException();
            future.get(remainingNanos, TimeUnit.NANOSECONDS);
            generated = holder[0];
        } catch (TimeoutException ex) {
            future.cancel(true);
            presetExecutor.purge();
            return result(Status.MODEL_UNAVAILABLE, false);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            future.cancel(true);
            presetExecutor.purge();
            return result(Status.MODEL_UNAVAILABLE, false);
        } catch (ExecutionException ex) {
            Throwable cause = ex.getCause();
            if (cause instanceof PresetOutboundDisabledException) return result(Status.OUTBOUND_DISABLED, false);
            return result(Status.MODEL_UNAVAILABLE, false);
        }
        if (generated == null || generated.status != Status.SUCCESS) {
            Status mapped = generated != null && generated.status == Status.OUTBOUND_DISABLED ? Status.OUTBOUND_DISABLED : Status.MODEL_UNAVAILABLE;
            return result(mapped, false);
        }
        if (generated.answer == null || generated.answer.trim().isEmpty() || generated.answer.length() > 8000
                || generated.citations == null || generated.citations.isEmpty() || generated.citations.size() > 20) return result(Status.INVALID_CITATION, false);
        List<Citation> verified = new ArrayList<>();
        for (Citation citation : generated.citations) {
            if (citation == null || citation.documentId == null || citation.fragmentId == null
                    || citation.quote == null || citation.quote.trim().isEmpty()
                    || citation.documentId.length() > 128 || citation.fragmentId.length() > 64 || citation.quote.length() > MAX_QUOTE_LENGTH) {
                return result(Status.INVALID_CITATION, false);
            }
            Citation match = null;
            for (Document doc : preset.evidence) {
                if (!doc.id.equals(citation.documentId)) continue;
                if ((citation.version != null && !doc.version.equals(citation.version))
                        || (citation.title != null && !doc.title.equals(citation.title))) continue;
                for (Fragment fragment : doc.fragments) {
                    if (fragment.id.equals(citation.fragmentId) && fragment.text.contains(citation.quote)) {
                        match = new Citation(doc.id, doc.title, doc.version, fragment.id, citation.quote);
                        break;
                    }
                }
            }
            if (match == null) return result(Status.INVALID_CITATION, false);
            verified.add(match);
        }
        synchronized (presetEvidenceMonitor) {
            for (Document doc : preset.evidence) {
                if (disabledPresetEvidenceIds.contains(doc.id)
                        || !doc.version.equals(expectedVersions.get(doc.id))
                        || !expectedRevisions.get(doc.id).equals(presetEvidenceRevisions.get(doc.id))) {
                    return result(Status.NO_EVIDENCE, false);
                }
            }
        }
        return new Answer(Status.SUCCESS, "仅验证原文字符串匹配，不证明医学充分性；不构成医疗建议。\n" + generated.answer, verified, false);
    }

    private boolean isCurrentUnchanged(Document evidenceDoc, Map<String, Long> expectedRevisions) {
        Document current = documents.get(evidenceDoc.id);
        return current != null && current.enabled
                && Objects.equals(expectedRevisions.get(evidenceDoc.id), documentRevisions.get(evidenceDoc.id));
    }

    private static Answer result(Status status, boolean demo) {
        return new Answer(status, null, Collections.emptyList(), demo);
    }
    static String searchTerm(String question) {
        String term = question.trim().toLowerCase(Locale.ROOT).replaceAll("[？?！!。\\s]+$", "");
        String[] prefixes = {"请问", "请告诉我", "我想知道", "关于"};
        String[] suffixes = {"应该怎么办", "该怎么办", "怎么办", "是什么", "有哪些建议", "如何处理", "怎么处理", "的建议"};
        for (String prefix : prefixes) {
            if (term.startsWith(prefix)) { term = term.substring(prefix.length()).trim(); break; }
        }
        for (String suffix : suffixes) {
            if (term.endsWith(suffix)) { term = term.substring(0, term.length() - suffix.length()).trim(); break; }
        }
        return term.length() < 2 ? "" : term;
    }
    private static void require(String value, String name) {
        if (value == null || value.trim().isEmpty()) throw new IllegalArgumentException(name + " is required");
    }
}
