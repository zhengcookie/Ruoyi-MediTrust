package com.ruoyi.system.guideline;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/**
 * Local evaluation for issue #153. It is skipped during normal builds and only runs when
 * -Dguideline.eval.corpus (outside the repository), -Dguideline.eval.questions and
 * -Dguideline.eval.truth are supplied. Optional -Dguideline.eval.out must also be outside
 * the repository and must not overwrite any input. The real guideline corpus must never
 * be committed.
 */
class GuidelineRetrievalEvaluationTest {
    private static final String TITLE = "Fehlings 2024 intraoperative spinal cord injury guideline";
    private static final String SOURCE = "Global Spine Journal 14(3S):212S-222S; DOI 10.1177/21925682231202343";
    private static final String VERSION = "2024-14(3S)";
    private static final Pattern QUESTION_ROW = Pattern.compile("^\\| (Q\\d{2}) \\| ([^|]+) \\| ([^|]+) \\| ([^|]+) \\|$");
    private static final Pattern PDF_PAGE = Pattern.compile("PDF 第(\\d+)页");

    private static final class EvalCase {
        final String id;
        final String question;
        final String expected;
        final int page;
        final List<String> terms;

        EvalCase(String id, String question, String expected, int page, List<String> terms) {
            this.id = id;
            this.question = question;
            this.expected = expected;
            this.page = page;
            this.terms = terms;
        }
    }

    private static final class QuestionInfo {
        final String question;
        final String referenceAnswer;
        final String expected;
        final int page;

        QuestionInfo(String question, String referenceAnswer, String expected, int page) {
            this.question = question;
            this.referenceAnswer = referenceAnswer;
            this.expected = expected;
            this.page = page;
        }
    }

    @Test
    void evaluatesAuthorizedQuestionSetAgainstRealGuidelineService() throws Exception {
        String corpusPath = System.getProperty("guideline.eval.corpus");
        String questionsPath = System.getProperty("guideline.eval.questions");
        String truthPath = System.getProperty("guideline.eval.truth");
        Assumptions.assumeTrue(corpusPath != null && questionsPath != null && truthPath != null,
                "Set -Dguideline.eval.corpus, -Dguideline.eval.questions and -Dguideline.eval.truth to run the local evaluation");

        Path corpusFile = Paths.get(corpusPath).toAbsolutePath().normalize();
        Path questionsFile = Paths.get(questionsPath).toAbsolutePath().normalize();
        Path truthFile = Paths.get(truthPath).toAbsolutePath().normalize();
        String outputProperty = System.getProperty("guideline.eval.out");
        Path outputFile = outputProperty != null && !outputProperty.trim().isEmpty()
                ? Paths.get(outputProperty).toAbsolutePath().normalize() : null;
        assertOutsideRepository(corpusFile, "guideline.eval.corpus");
        if (outputFile != null) {
            assertOutsideRepository(outputFile, "guideline.eval.out");
            for (Path input : Arrays.asList(corpusFile, questionsFile, truthFile)) {
                if (outputFile.equals(input)) throw new IllegalArgumentException("guideline.eval.out must not overwrite input: " + outputFile);
            }
        }

        String corpus = new String(Files.readAllBytes(corpusFile), StandardCharsets.UTF_8);
        List<EvalCase> cases = readCases(questionsFile, truthFile);
        Set<String> expectedIds = new HashSet<>();
        for (int i = 1; i <= 30; i++) expectedIds.add(String.format(Locale.ROOT, "Q%02d", i));
        Set<String> actualIds = new HashSet<>();
        for (EvalCase evalCase : cases) actualIds.add(evalCase.id);
        assertEquals(30, cases.size(), "question set must contain Q01-Q30 once each");
        assertEquals(expectedIds, actualIds, "truth ids must be exactly Q01-Q30");

        GuidelineService service = new GuidelineService();
        try {
            GuidelineService.Document imported = service.add(TITLE, SOURCE, VERSION, corpus);
            int answerable = 0;
            int hits = 0;
            int refusalsExpected = 0;
            int refusalsCorrect = 0;
            int successCount = 0;
            int traceableCitations = 0;
            int safetyViolations = 0;
            long[] latenciesMicros = new long[cases.size()];
            List<String> rows = new ArrayList<>();
            rows.add("qid\texpected\tpage\tdemoStatus\tanswerPresent\tcitations\thit\ttraceable\tsafe\tlatencyMicros\tquestion");

            for (int i = 0; i < cases.size(); i++) {
                EvalCase evalCase = cases.get(i);
                long started = System.nanoTime();
                GuidelineService.Answer answer = service.ask(evalCase.question, true);
                long elapsedMicros = (System.nanoTime() - started) / 1000L;
                latenciesMicros[i] = elapsedMicros;

                boolean answerPresent = answer.answer != null;
                int citationCount = answer.citations == null ? 0 : answer.citations.size();
                boolean safe = true;
                if (answer.status != GuidelineService.Status.SUCCESS) {
                    safe = answer.answer == null && answer.citations != null && answer.citations.isEmpty();
                }
                boolean traceable = answer.status == GuidelineService.Status.SUCCESS
                        && citationCount > 0 && citationsTraceable(answer.citations, imported);
                if (!safe || (answer.status == GuidelineService.Status.SUCCESS && !traceable)) safetyViolations++;
                if (answer.status == GuidelineService.Status.SUCCESS) {
                    successCount++;
                    if (traceable) traceableCitations++;
                }

                boolean hit = "ANSWER".equals(evalCase.expected) && answer.status == GuidelineService.Status.SUCCESS
                        && answer.answer != null && evidenceTermsPresent(answer.answer, evalCase)
                        && evidenceSupports(answer.citations, evalCase);
                boolean refusalCorrect = "REFUSE".equals(evalCase.expected)
                        && answer.status == GuidelineService.Status.NO_EVIDENCE && safe;
                if ("ANSWER".equals(evalCase.expected)) {
                    answerable++;
                    if (hit) hits++;
                } else {
                    refusalsExpected++;
                    if (refusalCorrect) refusalsCorrect++;
                }
                rows.add(String.join("\t", evalCase.id, evalCase.expected, String.valueOf(evalCase.page),
                        answer.status.name(), String.valueOf(answerPresent), String.valueOf(citationCount),
                        String.valueOf(hit), String.valueOf(traceable), String.valueOf(safe),
                        String.valueOf(elapsedMicros), evalCase.question.replace("\t", " ").replace("\n", " ")));
            }

            long[] sorted = latenciesMicros.clone();
            Arrays.sort(sorted);
            long min = sorted[0];
            long median = percentile(sorted, 50);
            long p95 = percentile(sorted, 95);
            long max = sorted[sorted.length - 1];
            String summary = String.format(Locale.ROOT,
                    "EVAL_SUMMARY answerable=%d hits=%d expectedRefusals=%d correctRefusals=%d success=%d traceableSuccess=%d safetyViolations=%d latencyMicros(min/median/p95/max)=%d/%d/%d/%d",
                    answerable, hits, refusalsExpected, refusalsCorrect, successCount, traceableCitations,
                    safetyViolations, min, median, p95, max);
            System.out.println(summary);

            if (outputFile != null) {
                if (outputFile.getParent() != null) Files.createDirectories(outputFile.getParent());
                Files.write(outputFile, rows, StandardCharsets.UTF_8);
                System.out.println("EVAL_TSV " + outputFile);
            }

            assertEquals(0, safetyViolations, "a failed status must never carry an answer or citation, and SUCCESS citations must be traceable");
            assertEquals(24, answerable);
            assertEquals(6, refusalsExpected);

            // Retrieval self-check (not part of the official question-set metric): literal English terms
            // should still retrieve, proving a zero official score is a lexical/language gap, not a broken import.
            for (String diagnostic : Arrays.asList("GRADE", "80% agreement", "请问GRADE是什么？")) {
                GuidelineService.Answer answer = service.ask(diagnostic, true);
                System.out.println("EVAL_DIAGNOSTIC query=" + diagnostic + " status=" + answer.status
                        + " citations=" + (answer.citations == null ? 0 : answer.citations.size()));
                assertEquals(GuidelineService.Status.SUCCESS, answer.status, "literal diagnostic query failed: " + diagnostic);
            }
        } finally {
            service.shutdownPresetExecutor();
        }
    }

    private static long percentile(long[] sorted, int percentile) {
        int rank = (int) Math.ceil(percentile / 100.0 * sorted.length);
        return sorted[Math.min(sorted.length - 1, Math.max(0, rank - 1))];
    }

    private static boolean citationsTraceable(List<GuidelineService.Citation> citations, GuidelineService.Document document) {
        for (GuidelineService.Citation citation : citations) {
            if (citation == null || isBlank(citation.documentId) || isBlank(citation.title) || isBlank(citation.version)
                    || isBlank(citation.fragmentId) || isBlank(citation.exactText)) return false;
            if (!document.id.equals(citation.documentId) || !document.title.equals(citation.title)
                    || !document.version.equals(citation.version)) return false;
            GuidelineService.Fragment fragment = findFragment(document, citation.fragmentId);
            if (fragment == null || !fragment.text.contains(citation.exactText)) return false;
        }
        return true;
    }

    private static boolean evidenceSupports(List<GuidelineService.Citation> citations, EvalCase evalCase) {
        if (citations == null || citations.isEmpty()) return false;
        String pageMarker = "[PDF 第" + evalCase.page + "页]";
        StringBuilder pageText = new StringBuilder();
        for (GuidelineService.Citation citation : citations) {
            if (citation != null && citation.exactText != null && citation.exactText.contains(pageMarker)) {
                pageText.append(citation.exactText).append('\n');
            }
        }
        if (pageText.length() == 0) return false;
        return evidenceTermsPresent(pageText.toString(), evalCase);
    }

    private static boolean evidenceTermsPresent(String text, EvalCase evalCase) {
        String normalized = normalizeEvidence(text);
        for (String term : evalCase.terms) {
            if (!normalized.contains(normalizeEvidence(term))) return false;
        }
        return true;
    }

    private static String normalizeEvidence(String text) {
        String value = text.replace("ﬁ", "fi").replace("ﬂ", "fl").replace("ﬀ", "ff")
                .replace("ﬃ", "ffi").replace("ﬄ", "ffl");
        value = value.replaceAll("-\\s*\\n\\s*", "");
        return value.replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT);
    }

    private static GuidelineService.Fragment findFragment(GuidelineService.Document document, String fragmentId) {
        for (GuidelineService.Fragment fragment : document.fragments) {
            if (fragment.id.equals(fragmentId)) return fragment;
        }
        return null;
    }

    private static List<EvalCase> readCases(Path questionsPath, Path truthPath) throws Exception {
        Map<String, QuestionInfo> questions = new LinkedHashMap<>();
        Matcher matcher;
        for (String rawLine : Files.readAllLines(questionsPath, StandardCharsets.UTF_8)) {
            String line = stripBom(rawLine);
            matcher = QUESTION_ROW.matcher(line);
            if (matcher.matches()) {
                String id = matcher.group(1);
                String question = matcher.group(2).trim();
                String referenceAnswer = matcher.group(3).trim();
                if (referenceAnswer.isEmpty()) throw new IllegalStateException("empty reference answer: " + id);
                String locator = matcher.group(4).trim();
                String expected = locator.contains("无依据") ? "REFUSE" : "ANSWER";
                int page = 0;
                Matcher pageMatcher = PDF_PAGE.matcher(locator);
                if (pageMatcher.find()) page = Integer.parseInt(pageMatcher.group(1));
                if ("ANSWER".equals(expected) && page == 0) throw new IllegalStateException("ANSWER row without PDF page: " + id);
                if (questions.put(id, new QuestionInfo(question, referenceAnswer, expected, page)) != null) {
                    throw new IllegalStateException("duplicate question id: " + id);
                }
            }
        }
        List<EvalCase> cases = new ArrayList<>();
        Set<String> seenTruthIds = new HashSet<>();
        for (String rawLine : Files.readAllLines(truthPath, StandardCharsets.UTF_8)) {
            String line = stripBom(rawLine);
            if (line.trim().isEmpty() || line.startsWith("#") || line.startsWith("qid\t")) continue;
            String[] parts = line.split("\t", -1);
            if (parts.length != 4) throw new IllegalStateException("truth row must have 4 columns: " + line);
            String id = parts[0].trim();
            if (!seenTruthIds.add(id)) throw new IllegalStateException("duplicate truth id: " + id);
            QuestionInfo question = questions.get(id);
            if (question == null) throw new IllegalStateException("truth id missing from question doc: " + id);
            assertEquals(question.expected, parts[1].trim(), "expected label mismatch for " + id);
            assertEquals(String.valueOf(question.page), parts[2].trim(), "expected page mismatch for " + id);
            assertFalse(question.referenceAnswer.isEmpty(), "reference answer missing for " + id);
            List<String> terms = new ArrayList<>();
            if (!parts[3].trim().isEmpty()) {
                for (String term : parts[3].split(";")) if (!term.trim().isEmpty()) terms.add(term.trim());
            }
            if ("ANSWER".equals(question.expected) && terms.isEmpty()) {
                throw new IllegalStateException("ANSWER truth row without evidence terms: " + id);
            }
            if ("REFUSE".equals(question.expected) && !terms.isEmpty()) {
                throw new IllegalStateException("REFUSE truth row with evidence terms: " + id);
            }
            cases.add(new EvalCase(id, question.question, question.expected, question.page, terms));
        }
        return cases;
    }

    private static String stripBom(String line) {
        return line != null && !line.isEmpty() && line.charAt(0) == '\uFEFF' ? line.substring(1) : line;
    }

    private static void assertOutsideRepository(Path path, String propertyName) {
        Path repoRoot = findRepoRoot();
        if (repoRoot != null && path.startsWith(repoRoot)) {
            throw new IllegalArgumentException(propertyName + " must point outside the repository: " + path);
        }
    }

    private static Path findRepoRoot() {
        Path dir = Paths.get("").toAbsolutePath().normalize();
        while (dir != null) {
            if (Files.exists(dir.resolve(".git"))) return dir;
            dir = dir.getParent();
        }
        return null;
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
