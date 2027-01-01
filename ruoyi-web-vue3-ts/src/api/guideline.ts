import server from "@/utils/request";

export interface GuidelineDocument {
  id: string;
  title: string;
  source: string;
  version: string;
  content: string;
  enabled: boolean;
}

export interface GuidelineAnswer {
  status: "SUCCESS" | "NO_EVIDENCE" | "MODEL_UNAVAILABLE" | "INVALID_CITATION";
  answer: string | null;
  citations: { documentId: string; title: string; version: string; fragmentId: string; exactText: string; quote: string }[];
  demo: boolean;
}

export function listGuidelines() {
  return server.request<GuidelineDocument[]>({ url: "/medical/guidelines", method: "get" });
}

export function importGuideline(data: Omit<GuidelineDocument, "id" | "enabled">) {
  return server.request<GuidelineDocument>({ url: "/medical/guidelines", method: "post", headers: { repeatSubmit: false }, data });
}

export function disableGuideline(id: string) {
  return server.request({ url: `/medical/guidelines/${encodeURIComponent(id)}/disable`, method: "post" });
}

export function askGuideline(question: string, demo: boolean) {
  return server.request<GuidelineAnswer>({ url: "/medical/guidelines/qa", method: "post", headers: { repeatSubmit: false }, data: { question, demo } });
}
