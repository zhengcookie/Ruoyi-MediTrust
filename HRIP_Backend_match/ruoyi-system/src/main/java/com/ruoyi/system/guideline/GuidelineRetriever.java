package com.ruoyi.system.guideline;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Offline bilingual lexical retriever for general guideline QA (not used by preset /qa/preset).
 * Pure local computation: Chinese medical/statistical terms map to English equivalents and
 * fragments are ranked with BM25 plus phrase/proximity evidence. No text leaves the process.
 * Out-of-scope instance-fact requests (specific local patients, procurement prices, software
 * project acceptance, external sharing approvals) are refused before scoring.
 */
final class GuidelineRetriever {
    private static final double MIN_SCORE = 4.0;
    private static final double COVERAGE_THRESHOLD = 0.5;
    private static final double RELATIVE_SCORE_RATIO = 0.45;
    private static final int MAX_PICKED = 4;
    private static final double K1 = 1.2;
    private static final double B = 0.75;
    private static final double PROXIMITY_BONUS = 4.0;
    private static final double LITERAL_PHRASE_WEIGHT = 6.0;

    private static final Pattern TOKEN = Pattern.compile("[a-z0-9]+(?:\\.[0-9]+)?");
    private static final Pattern NUM_REC = Pattern.compile("(?:建议|推荐|第)\\s*(\\d+)\\s*(?:条|项|款)?");
    private static final Pattern RAW_TOKEN = Pattern.compile("[A-Za-z]+(?:-[A-Za-z]+)?|\\d+(?:[.,]\\d+)?%?");
    private static final String[] SUFFIXES = {"ological", "logical", "ation", "tion", "ing", "ous", "ic", "al", "ed", "s"};
    private static final String SURNAMES = "张王李赵刘陈杨黄周吴徐孙马朱胡郭何林罗郑梁谢宋唐许韩冯邓曹彭曾田董袁潘蒋蔡杜叶程魏苏吕丁任沈姚卢姜崔钟谭陆汪范金石廖贾夏方白邹孟熊秦邱江尹薛段雷侯龙史陶";
    private static final List<Pattern> OUT_OF_SCOPE_GUARDS = Arrays.asList(
        Pattern.compile("某患者|某病人|患者(?=[" + SURNAMES + "])[\\u4e00-\\u9fa5]{1,2}(?=[的吗？，。\\s]|$)"),
        Pattern.compile("明日|明天"),
        Pattern.compile("本院|我院|本科室|采购价格|采购价|采购成本"),
        Pattern.compile("(?:本|该|这个|该个)(?:项目|系统|平台|软件)"),
        Pattern.compile("发送给|上传给|共享给|外发给|传输给"),
        Pattern.compile("医生验收|通过验收|通过.*验收|验收了吗")
    );

    private static final Object[][] LEX = {
        {"证据质量", "quality of evidence", 3.0}, {"证据级别", "quality of evidence", 3.0}, {"证据等级", "quality of evidence", 3.0},
        {"推荐强度", "strength of recommendation", 3.0}, {"推荐级别", "strength of recommendation", 3.0},
        {"非常低", "very low", 2.5}, {"极低", "very low", 2.5},
        {"强推荐", "strong recommendation", 2.5}, {"弱推荐", "weak recommendation", 2.5},
        {"证据", "evidence", 1.2}, {"建议", "recommendation", 1.2}, {"推荐", "recommendation", 1.2},
        {"高风险", "high risk", 2.5}, {"风险", "risk", 1.0}, {"脊柱手术", "spine surgery", 2.5}, {"脊柱", "spine", 1.2}, {"手术", "surgery", 1.2},
        {"术中", "intraoperative", 2.5}, {"脊髓损伤", "spinal cord injury", 3.0}, {"脊髓病", "myelopathy", 3.0},
        {"脊髓", "spinal cord", 2.0}, {"损伤", "injury", 1.5},
        {"神经电生理", "neurophysiologic", 2.0}, {"电生理", "neurophysiologic", 1.8}, {"监测方式", "monitoring", 2.0}, {"监测", "monitoring", 2.2},
        {"体感诱发电位", "somatosensory evoked potentials SSEPs", 3.0}, {"运动诱发电位", "motor evoked potentials MEPs", 3.0},
        {"肌电图", "electromyography EMG", 3.0}, {"多模态", "multimodal neuromonitoring", 2.5},
        {"共识", "consensus", 3.0}, {"同意", "agreement", 2.5},
        {"框架", "framework grade", 2.0}, {"开发", "develop", 1.0}, {"制定", "develop", 1.0}, {"工作组", "guidelines development group GDG", 3.0},
        {"采用", "employed", 1.5}, {"使用", "use", 1.0},
        {"识别", "identified", 2.5}, {"主动", "proactively", 2.5}, {"及时", "proactively", 2.0},
        {"讨论", "discussions", 3.0}, {"多学科", "multi-disciplinary multidisciplinary", 3.0},
        {"方案", "protocol", 2.5}, {"路径", "care pathway", 2.0}, {"包含", "including", 1.0}, {"摘要", "abstract", 2.5},
        {"髓内", "intramedullary", 3.5}, {"肿瘤", "tumor", 2.5}, {"畸形", "deformity", 2.5}, {"先天性", "congenital", 2.5},
        {"不稳定", "unstable", 2.5}, {"骨折", "fractures", 2.5}, {"压迫", "compression", 3.0},
        {"包括", "including", 1.0}, {"情况", "conditions", 1.0},
        {"诊断准确性", "diagnostic accuracy DTA", 3.0}, {"准确性", "accuracy", 2.5}, {"综述", "systematic review", 2.5},
        {"纳入", "included", 3.0}, {"研究", "study", 1.3},
        {"患者", "patients", 1.0}, {"合计", "total", 2.0}, {"涉及", "consisting", 1.5}, {"前瞻性", "prospective", 3.5},
        {"报告", "presented data", 2.5}, {"数据", "data", 1.5},
        {"评估", "assessment", 2.0}, {"四组", "four groups", 3.0}, {"下调", "downgraded", 3.5},
        {"为什么", "because", 1.0}, {"低质量", "low quality of the evidence", 3.0}, {"可能", "may", 0.8}, {"强", "strong", 1.5},
        {"方法", "methodology", 1.2}, {"目的", "objective", 1.5}, {"结论", "conclusion", 1.5},
        {"预防", "prevention", 1.5}, {"管理", "manage", 1.5}, {"并发症", "complications", 1.5}, {"检查清单", "checklists", 2.0},
    };

    private static final List<LexEntry> LEX_SORTED = new ArrayList<>();
    static {
        for (Object[] row : LEX) LEX_SORTED.add(new LexEntry((String) row[0], (String) row[1], (Double) row[2]));
        // Stable sort: longest Chinese phrase first, original order on ties.
        LEX_SORTED.sort(Comparator.comparingInt((LexEntry e) -> e.zh.length()).reversed());
    }

    private static final class LexEntry {
        final String zh, en;
        final double weight;
        LexEntry(String zh, String en, double weight) { this.zh = zh; this.en = en.toLowerCase(Locale.ROOT); this.weight = weight; }
    }

    private static final class Concept {
        final String phrase;
        final List<String> words;
        final double weight;
        Concept(String phrase, List<String> words, double weight) { this.phrase = phrase; this.words = words; this.weight = weight; }
    }

    static final class Match {
        final GuidelineService.Document document;
        final GuidelineService.Fragment fragment;
        final int fragmentIndex;
        Match(GuidelineService.Document document, GuidelineService.Fragment fragment, int fragmentIndex) {
            this.document = document; this.fragment = fragment; this.fragmentIndex = fragmentIndex;
        }
    }

    private static final class Scored {
        final Match match;
        final double score, coverage;
        Scored(Match match, double score, double coverage) { this.match = match; this.score = score; this.coverage = coverage; }
    }

    private GuidelineRetriever() { }

    static boolean isOutOfScope(String question) {
        for (Pattern pattern : OUT_OF_SCOPE_GUARDS) if (pattern.matcher(question).find()) return true;
        return false;
    }

    static List<Match> rank(String question, List<GuidelineService.Document> enabledDocuments) {
        if (isOutOfScope(question)) return Collections.emptyList();
        List<Match> candidates = new ArrayList<>();
        for (GuidelineService.Document d : enabledDocuments) {
            if (!d.enabled) continue;
            for (int i = 0; i < d.fragments.size(); i++) candidates.add(new Match(d, d.fragments.get(i), i));
        }
        if (candidates.isEmpty()) return Collections.emptyList();

        int n = candidates.size();
        List<List<String>> docTokens = new ArrayList<>(n);
        List<String> lowerTexts = new ArrayList<>(n);
        double totalLength = 0;
        for (Match m : candidates) {
            String lower = m.fragment.text.toLowerCase(Locale.ROOT);
            lowerTexts.add(lower);
            List<String> toks = tokenize(lower);
            docTokens.add(toks);
            totalLength += toks.size();
        }
        double avgdl = totalLength / n;

        String literalTerm = GuidelineService.searchTerm(question);
        boolean literalInCorpus = false;
        if (literalTerm.length() >= 2) {
            for (String lower : lowerTexts) {
                if (lower.contains(literalTerm)) { literalInCorpus = true; break; }
            }
        } else {
            literalTerm = "";
        }

        List<Concept> concepts = buildConcepts(question);
        Set<String> neededWords = new HashSet<>();
        for (Concept c : concepts) neededWords.addAll(c.words);

        // Cache positions of needed query words inside each fragment token list, and document frequencies.
        List<Map<String, int[]>> positionsPerDoc = new ArrayList<>(n);
        Map<String, Integer> documentFrequency = new HashMap<>();
        for (String w : neededWords) documentFrequency.put(w, 0);
        for (int i = 0; i < n; i++) {
            List<String> toks = docTokens.get(i);
            Map<String, List<Integer>> raw = new HashMap<>();
            for (int p = 0; p < toks.size(); p++) {
                String dt = toks.get(p);
                for (String qw : neededWords) {
                    if (matchesWord(qw, dt)) raw.computeIfAbsent(qw, k -> new ArrayList<>()).add(p);
                }
            }
            Map<String, int[]> byWord = new HashMap<>();
            for (Map.Entry<String, List<Integer>> e : raw.entrySet()) {
                int[] arr = new int[e.getValue().size()];
                for (int k = 0; k < arr.length; k++) arr[k] = e.getValue().get(k);
                byWord.put(e.getKey(), arr);
            }
            positionsPerDoc.add(byWord);
        }
        for (String qw : neededWords) {
            int dfw = 0;
            for (Map<String, int[]> m : positionsPerDoc) if (m.containsKey(qw) && m.get(qw).length > 0) dfw++;
            documentFrequency.put(qw, dfw);
        }

        List<Scored> scored = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            double maxw = 0.0, total = 0.0, covW = 0.0;
            List<int[]> positions = new ArrayList<>();
            for (Concept cp : concepts) {
                maxw += cp.weight;
                double cscore = 0.0, covered = 0.0;
                List<Integer> cpPos = new ArrayList<>();
                for (String qw : cp.words) {
                    int[] pos = positionsPerDoc.get(i).get(qw);
                    int tf = pos == null ? 0 : pos.length;
                    if (tf > 0) {
                        covered += 1.0;
                        int dfw = documentFrequency.get(qw);
                        double idf = Math.log(1 + (n - dfw + 0.5) / (dfw + 0.5));
                        double dl = docTokens.get(i).size();
                        cscore += idf * (tf * (K1 + 1)) / (tf + K1 * (1 - B + B * dl / avgdl));
                        for (int p : pos) cpPos.add(p);
                    }
                }
                Collections.sort(cpPos);
                int[] posArr = new int[cpPos.size()];
                for (int k = 0; k < posArr.length; k++) posArr[k] = cpPos.get(k);
                positions.add(posArr);
                double perWord = cp.words.isEmpty() ? 0.0 : cscore / Math.sqrt(cp.words.size());
                boolean phraseHit = !cp.phrase.isEmpty() && lowerTexts.get(i).contains(cp.phrase);
                double wfrac = cp.words.isEmpty() ? 0.0 : covered / cp.words.size();
                double covAdd = phraseHit ? 1.0 : wfrac * 0.8;
                total += cp.weight * (perWord * (phraseHit ? 1.5 : 1.0) + (phraseHit && cp.phrase.indexOf(' ') >= 0 ? 3.0 : 0.0));
                covW += covAdd * cp.weight;
            }
            int pairs = 0;
            for (int a = 0; a < positions.size(); a++) {
                int[] pa = positions.get(a);
                if (pa.length == 0) continue;
                for (int b = a + 1; b < positions.size(); b++) {
                    int[] pb = positions.get(b);
                    if (pb.length == 0) continue;
                    if (near(pa, pb)) pairs++;
                }
            }
            total += PROXIMITY_BONUS * pairs * 0.5;
            if (literalInCorpus) {
                maxw += LITERAL_PHRASE_WEIGHT;
                if (lowerTexts.get(i).contains(literalTerm)) {
                    total += LITERAL_PHRASE_WEIGHT;
                    covW += LITERAL_PHRASE_WEIGHT;
                }
            }
            scored.add(new Scored(candidates.get(i), total, maxw > 0 ? covW / maxw : 0.0));
        }

        scored.sort((a, b) -> {
            int c = Double.compare(b.score, a.score);
            if (c != 0) return c;
            c = a.match.document.id.compareTo(b.match.document.id);
            return c != 0 ? c : Integer.compare(a.match.fragmentIndex, b.match.fragmentIndex);
        });
        List<Match> picked = new ArrayList<>();
        if (!scored.isEmpty() && scored.get(0).score >= MIN_SCORE && scored.get(0).coverage >= COVERAGE_THRESHOLD) {
            double topScore = scored.get(0).score;
            for (Scored s : scored) {
                if (picked.size() >= MAX_PICKED) break;
                if (s.score >= MIN_SCORE && s.score >= topScore * RELATIVE_SCORE_RATIO) picked.add(s.match);
            }
        }
        return picked;
    }

    private static boolean near(int[] a, int[] b) {
        if (Math.abs(a[0] - b[0]) <= 8) return true;
        for (int i = 0; i < Math.min(5, a.length); i++) {
            for (int j = 0; j < Math.min(5, b.length); j++) if (Math.abs(a[i] - b[j]) <= 8) return true;
        }
        return false;
    }

    private static List<Concept> buildConcepts(String question) {
        boolean[] used = new boolean[question.length()];
        List<Concept> raw = new ArrayList<>();
        for (LexEntry entry : LEX_SORTED) {
            int pos = 0;
            while (true) {
                int idx = question.indexOf(entry.zh, pos);
                if (idx < 0) break;
                pos = idx + entry.zh.length();
                boolean overlap = false;
                for (int k = idx; k < idx + entry.zh.length(); k++) if (used[k]) { overlap = true; break; }
                if (overlap) continue;
                for (int k = idx; k < idx + entry.zh.length(); k++) used[k] = true;
                raw.add(new Concept(entry.en, tokenize(entry.en), entry.weight));
            }
        }
        Matcher nm = NUM_REC.matcher(question);
        while (nm.find()) {
            raw.add(new Concept("recommendation " + nm.group(1), Arrays.asList("recommendation", nm.group(1)), 5.0));
        }
        Matcher tm = RAW_TOKEN.matcher(question);
        while (tm.find()) {
            String tok = tm.group().toLowerCase(Locale.ROOT);
            List<String> words = tokenize(tok);
            if (words.isEmpty()) continue;
            double w = (tok.indexOf('%') >= 0 || tok.indexOf('.') >= 0) ? 4.0 : (isAsciiLetters(tok) && tok.length() <= 6 ? 3.0 : 2.5);
            raw.add(new Concept(tok, words, w));
        }
        Map<String, Concept> byPhrase = new LinkedHashMap<>();
        for (Concept c : raw) {
            Concept existing = byPhrase.get(c.phrase);
            if (existing == null || c.weight > existing.weight) byPhrase.put(c.phrase, c);
        }
        return new ArrayList<>(byPhrase.values());
    }

    private static boolean isAsciiLetters(String s) {
        if (s.isEmpty()) return false;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) < 'a' || s.charAt(i) > 'z') return false;
        return true;
    }

    private static boolean isDigitsOnly(String s) {
        if (s.isEmpty()) return false;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) < '0' || s.charAt(i) > '9') return false;
        return true;
    }

    private static boolean matchesWord(String qw, String dt) {
        if (dt.equals(qw)) return true;
        if (qw.length() >= 7 && dt.startsWith(qw.substring(0, Math.max(5, qw.length() - 3)))) return true;
        if (isDigitsOnly(qw)) return false;
        for (String suf : SUFFIXES) {
            if (qw.endsWith(suf) && qw.length() - suf.length() >= 4) {
                if (dt.equals(qw.substring(0, qw.length() - suf.length()))) return true;
            }
        }
        return qw.endsWith("ies") && qw.length() > 5 && dt.equals(qw.substring(0, qw.length() - 3) + "y");
    }

    private static List<String> tokenize(String lowerText) {
        List<String> out = new ArrayList<>();
        Matcher m = TOKEN.matcher(lowerText);
        while (m.find()) out.add(m.group());
        return out;
    }
}
