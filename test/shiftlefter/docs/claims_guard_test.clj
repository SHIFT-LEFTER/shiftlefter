(ns shiftlefter.docs.claims-guard-test
  "sl-c809 (stage 2 sitting ruling S25): the derived-denials claims are the
   law for every sentence written about the feature. The guard holds, in
   both directions: the scope line and the three may-say sentences are
   PRESENT where they belong, and the may-not-say phrases are ABSENT — in
   the docs page (the guide), its details page (sl-mgkv: the exact rules,
   moved off the guide), the two agent topics, the release notes' derived-denials
   entries and (when the proofs checkout is beside this repo) the Conduit
   acceptance record. The docs page's own \"does not show\" paragraph is
   exempt by an explicit marker, never by a loose pattern (pin P5)."
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [shiftlefter.denials.planner :as planner]))

(defn- wrapped
  "A regex for `sentence` verbatim, any run of whitespace standing for a
   line wrap; `N` stands for a number."
  [sentence]
  (re-pattern (str/join "\\s+" (map #(if (= "N" %) "\\d+" (java.util.regex.Pattern/quote %))
                                    (str/split sentence #" ")))))

(def ^:private may-say
  "S25's three sentences; the third with its numbers (N), which the Conduit
   acceptance record fills in."
  (mapv wrapped
        ["Declare who may reach each page and control you want to test. ShiftLefter derives every denial and checks each one in a real browser, as each kind of user."
         "A denial counts only when the same browser was shown to be logged in."
         "Demonstrated on a pre-existing application we did not write (Conduit): N page denials and N control denials, and a deliberately removed route guard was caught."]))

(def ^:private may-not-say
  ["works on real apps" "finds access-control bugs" "tests authorization" "compliance"
   "forbidden page" "refusal shown in place" "refusals shown in place" "three roles"])

(def ^:private exempt-open "<!-- claims: may-not-say -->")
(def ^:private exempt-close "<!-- /claims: may-not-say -->")

(defn- without-exempt
  "The text with the explicitly marked paragraph removed."
  [text]
  (let [open (str/index-of text exempt-open)
        close (str/index-of text exempt-close)]
    (if (and open close)
      (str (subs text 0 open) (subs text (+ close (count exempt-close))))
      text)))

(defn- scope-line-re
  "The scope line, verbatim, with any run of whitespace standing for a line
   wrap."
  []
  (wrapped planner/scope-sentence))

(defn- denials-changelog-entries
  "The current release's CHANGELOG entries whose title is the feature's —
   `**Derived denials…` — as one text (the release notes' source)."
  []
  (let [text (slurp "CHANGELOG.md")
        release (first (rest (str/split text #"(?m)^# Changelog: ")))
        entries (rest (str/split release #"<!-- entry: "))]
    (str/join "\n" (filter #(re-find #"(?m)^- \*\*Derived denials" %) entries))))

(def ^:private proofs-record
  "The Conduit acceptance record, when the sibling checkout is present."
  (io/file (System/getProperty "user.home") "dev/shiftlefter-proofs/conduit/runs/2026-11-15-acceptance.md"))

(defn- surfaces []
  (cond-> {:docs-page (slurp "docs/derived-denials.md")
           :details-page (slurp "docs/derived-denials-details.md")
           :denials-topic (slurp (io/resource "shiftlefter/agent_docs/denials.md"))
           :record-topic (slurp (io/resource "shiftlefter/agent_docs/denials-record.md"))
           :changelog (denials-changelog-entries)}
    (.exists proofs-record) (assoc :conduit-record (slurp proofs-record))))

(deftest the-forbidden-phrases-are-absent-everywhere
  (doseq [[nm text] (surfaces)
          phrase may-not-say]
    (testing (str (name nm) " never says " (pr-str phrase))
      (is (not (str/includes? (str/lower-case (without-exempt text)) phrase))))))

(deftest the-scope-line-is-present-verbatim-where-it-belongs
  (let [re (scope-line-re)]
    (doseq [[nm text] (surfaces)]
      (testing (str (name nm) " carries the scope line")
        (is (re-find re text))))))

(deftest the-three-may-say-sentences-are-present-where-they-belong
  (let [{:keys [docs-page changelog conduit-record]} (surfaces)]
    (doseq [[nm text] (cond-> {:docs-page docs-page :changelog changelog}
                        conduit-record (assoc :conduit-record conduit-record))
            re may-say]
      (testing (str (name nm) " says " (pr-str (str re)))
        (is (re-find re text))))))

(deftest the-exempt-marker-is-explicit-and-closed
  (let [page (slurp "docs/derived-denials.md")]
    (is (str/includes? page exempt-open))
    (is (str/includes? page exempt-close))
    (is (< (str/index-of page exempt-open) (str/index-of page exempt-close)))
    (testing "the exempt paragraph is the only place a forbidden phrase appears on the page"
      (is (some #(str/includes? (str/lower-case page) %) may-not-say)
          "the page does name what it does not show — inside the marker"))))
