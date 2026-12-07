(ns shiftlefter.runner.report.junit
  "JUnit-XML reporter (sl-40to) — the third REPORT-plane reporter, joining
   console (stderr) and EDN (stdout). It accumulates scrubbed scenario
   envelopes and materializes one JUnit-XML file at run-end so any CI
   (GitLab/GitHub/Jenkins) can ingest results natively.

   JUnit is deliberately the LOSSY INTEROP SUBSET: a flat
   testsuites/testsuite/testcase model. Anything that doesn't fit (rich
   step provenance, attachments) belongs in a future SL-native reporter;
   the envelope already carries everything. There is no official JUnit
   spec — we target the common consumer subset (testmoapp/junitxml +
   llg.cubic.org) and net correctness three ways: a community XSD, a
   parse-back property (clojure.xml, zero deps), and a real CI ingest.

   ## Invariants upheld

   - RED <=> NONZERO: the XML contains >=1 <failure>/<error> iff the run's
     exit code is nonzero. Pending mirrors the exit code via :allow-pending?
     (D2): allowed => <skipped>, strict => <failure type='pending'>.
   - testcase identity is stable across runs: name=:pickle/name (with a
     ' (example N)' suffix disambiguating identical outline-row names),
     classname=feature name. The :pickle/id UUID appears NOWHERE — CI
     history keys on classname+name.
   - Loud failure (reporter invariant 4): a file-write error throws.

   ## Mapping

   - <testsuites name=PROJECT>            — one run-scope
   - <testsuite name='Feature: X' …>      — one feature file; <properties>
     carry shiftlefter.version; timestamp=run start (ISO-8601 UTC,
     no offset); hostname for XSD validity.
   - <testcase name=SCENARIO classname=FEATURE file=REL line=SCENARIO-LINE
     time=SECONDS>                        — one scenario (macro-proof:
     expansion multiplies steps, never scenarios). <system-out> carries the
     authored-primary step transcript (D6).
   - <system-err> on each feature <testsuite> (sl-j2c3) — the run's config,
     glossary and tag warnings, the console's stderr lines. Absent when the
     run has none."
  (:require [clojure.string :as str]
            [shiftlefter.attachments :as attachments]
            [shiftlefter.denials.result-view :as result-view]
            [shiftlefter.denials.verdict :as verdict]
            [shiftlefter.runner.reporter :as reporter]))

;; -----------------------------------------------------------------------------
;; Sanitization (browser console junk WILL appear in messages/transcripts)
;; -----------------------------------------------------------------------------

(def ^:private ansi-escape-re
  ;; CSI sequences: ESC [ <params> <final-byte>. Covers color/cursor codes.
  #"\x1b\[[0-9;?]*[ -/]*[@-~]")

(defn- xml-char?
  "XML 1.0's Char production: #x9 | #xA | #xD | [#x20-#xD7FF] |
   [#xE000-#xFFFD] | [#x10000-#x10FFFF]. An allow-list (sl-w2d5): what is
   not in it never reaches the file."
  [cp]
  (or (= cp 0x9) (= cp 0xA) (= cp 0xD)
      (<= 0x20 cp 0xD7FF)
      (<= 0xE000 cp 0xFFFD)
      (<= 0x10000 cp 0x10FFFF)))

(defn- xml-chars-only
  "`s` with every code point outside XML 1.0's Char replaced by U+FFFD, so
   the reader sees something was there. Walks code points: a surrogate PAIR
   is one supplementary character (kept); a lone surrogate is not a Char
   (replaced)."
  [^String s]
  (if (.allMatch (.codePoints s) (reify java.util.function.IntPredicate
                                   (test [_ cp] (xml-char? cp))))
    s
    (let [sb (StringBuilder. (count s))]
      (.forEach (.codePoints s)
                (reify java.util.function.IntConsumer
                  (accept [_ cp]
                    (if (xml-char? cp)
                      (.appendCodePoint sb cp)
                      (.append sb \uFFFD)))))
      (str sb))))

(defn clean
  "Strip ANSI escapes, then replace with U+FFFD every character XML 1.0
   does not allow (sl-w2d5: C0 controls, U+FFFE/U+FFFF, lone surrogates —
   before, only C0 controls were dropped, and U+FFFF in page text cost a
   parser the whole file), in arbitrary text (message attributes and
   system-out transcripts). nil-safe."
  [s]
  (when s
    (-> (str s)
        (str/replace ansi-escape-re "")
        xml-chars-only)))

;; -----------------------------------------------------------------------------
;; Minimal XML emitter (hand-rolled, zero deps; kept tight per the sl-40to
;; revisit trigger — a second XML surface or >~100 lines => reach for data.xml)
;; -----------------------------------------------------------------------------

(defn- escape-attr [s]
  (-> (str s)
      (str/replace "&" "&amp;")
      (str/replace "<" "&lt;")
      (str/replace ">" "&gt;")
      (str/replace "\"" "&quot;")
      (str/replace "\n" "&#10;")
      (str/replace "\t" "&#9;")
      (str/replace "\r" "&#13;")))

(defn- escape-text [s]
  (-> (str s)
      (str/replace "&" "&amp;")
      (str/replace "<" "&lt;")
      (str/replace ">" "&gt;")))

(defn- cdata
  "Wrap text in CDATA, splitting any literal ]]> across two sections so it
   cannot terminate the block early."
  [s]
  (str "<![CDATA[" (str/replace (str s) "]]>" "]]]]><![CDATA[>") "]]>"))

(defn- render-attrs [attrs]
  ;; nil-valued attrs are dropped (optional attributes like file/line).
  ;; sl-8z3v: every value is cleaned HERE, so no call site can forget it —
  ;; one illegal control character in one message would otherwise cost the
  ;; consumer the whole file.
  (->> attrs
       (keep (fn [[k v]] (when (some? v) (str " " (name k) "=\"" (escape-attr (clean v)) "\""))))
       (apply str)))

(declare render-node)

(defn- render-element [{:keys [tag attrs content]}]
  (let [open (str "<" tag (render-attrs attrs))]
    (if (seq content)
      (str open ">" (apply str (map render-node content)) "</" tag ">")
      (str open "/>"))))

(defn- render-node [node]
  (cond
    (nil? node)      ""
    (string? node)   (escape-text (clean node))
    (:cdata node)    (cdata (clean (:cdata node)))
    :else            (render-element node)))

(defn- el
  "Build an XML element node. content entries may be elements, strings
   (text-escaped), or {:cdata s}."
  ([tag attrs] (el tag attrs nil))
  ([tag attrs content] {:tag tag :attrs attrs :content (vec (remove nil? content))}))

;; -----------------------------------------------------------------------------
;; Duration / timing helpers
;; -----------------------------------------------------------------------------

(defn- secs
  "Format milliseconds as JUnit seconds (3dp, ROOT locale so the decimal is a
   dot). nil => 0.000."
  [ms]
  (String/format java.util.Locale/ROOT "%.3f" (object-array [(/ (double (or ms 0)) 1000.0)])))

(defn- scenario-ms [scenario]
  (or (:duration-ms scenario)
      (reduce + 0.0 (keep :duration-ms (:steps scenario)))))

;; -----------------------------------------------------------------------------
;; Step transcript (system-out) — authored-primary macro rendering (D6)
;; -----------------------------------------------------------------------------

(defn- expanded-child? [step]
  (= :expanded (get-in step [:step :step/macro :role])))

(defn- macro-counts
  "Map [macro-key call-site-line] -> :step-count, read off the synthetic
   wrapper steps (:role :call). Expanded children carry :index but NOT
   :step-count, so they look up their total M here."
  [steps]
  (into {}
        (keep (fn [s]
                (let [macro (get-in s [:step :step/macro])]
                  (when (= :call (:role macro))
                    [[(:key macro) (get-in macro [:call-site :line])]
                     (:step-count macro)])))
              steps)))

(defn- child-total [macro counts]
  (get counts [(:key macro) (get-in macro [:call-site :line])]))

(defn- step-line
  "One transcript line for a step. Expanded macro children get a per-line
   ASCII marker '+ [<key> N/M] …' (indentation is NOT the delimiter — CI UIs
   mangle whitespace; marker absence ends the expansion)."
  [step counts]
  (let [s (:step step)
        kw (:step/keyword s)
        text (:step/text s)
        status (name (:status step))
        dur (secs (:duration-ms step))
        base (str kw " " text " [" status "] (" dur "s)")]
    (if (expanded-child? step)
      (let [macro (:step/macro s)
            n (inc (or (:index macro) 0))
            m (child-total macro counts)]
        (str "+ [" (:key macro) " " n "/" (or m "?") "] " base))
      base)))

(defn- hook-line
  "One transcript line for a lifecycle hook record (sl-esq): ASCII marker
   discipline like the macro '+' lines — `hook reset-db [before] [ok]
   (0.012s)`. :contributed keys ride along when present."
  [record]
  (str "hook " (:name record)
       " [" (name (:phase record)) "]"
       " [" (name (:status record)) "]"
       " (" (secs (:duration-ms record)) "s)"
       (when-let [contributed (seq (:contributed record))]
         (str " -> " (str/join ", " (map str contributed))))))

(defn- attachment-line
  "One transcript line per attachment ref (sl-l9nj). Healthy refs use the
   Jenkins JUnit-Attachments convention — `[[ATTACHMENT|<absolute path>]]`
   — with relative (group-root-relative) paths absolutized against the
   run-ctx :artifacts-root. Errored refs get a plain FAILED line instead
   of an [[ATTACHMENT]] pointer: the failure message is the signal, and
   the .err evidence file (sl-yynw F7) stays unpromoted — failed captures
   visible, never linkable. A relative ref with no root to resolve
   against (hand-built envelopes) degrades to a plain named line."
  [artifacts-root ref]
  (let [kind (name (:attachment/kind ref))]
    (if-let [err (:attachment/error ref)]
      (str "attachment " kind " FAILED: " err)
      (if-let [abs (attachments/resolve-ref-path artifacts-root
                                                 (:attachment/path ref))]
        (str "[[ATTACHMENT|" abs "]]")
        (str "attachment " kind ": " (:attachment/path ref))))))

(defn- transcript
  "Scenario transcript: before-phase hook lines above the steps, after-phase
   below — mirroring actual execution order; each step's attachment lines
   directly under its step line, scenario-level attachment lines at the
   tail (sl-l9nj). Hook-less, attachment-less scenarios are byte-identical
   to before."
  [scenario counts artifacts-root]
  (let [hooks (:hooks scenario)
        befores (filter #(= :before (:phase %)) hooks)
        afters (filter #(= :after (:phase %)) hooks)]
    (str/join "\n" (concat (map hook-line befores)
                           (mapcat (fn [step]
                                     (cons (step-line step counts)
                                           (map #(attachment-line artifacts-root %)
                                                (:attachments step))))
                                   (:steps scenario))
                           (map hook-line afters)
                           (map #(attachment-line artifacts-root %)
                                (:attachments scenario))))))

;; -----------------------------------------------------------------------------
;; Failure / error / skipped classification
;; -----------------------------------------------------------------------------

(defn- synthetic? [step]
  (true? (get-in step [:step :step/synthetic?])))

(defn- first-step-of-status
  "The first NON-synthetic step with `status`. Synthetic macro wrappers carry
   a rolled-up status (and sit BEFORE their children) but hold no :error and
   no leaf text — skipping them lands on the real failing/pending leaf, so the
   <failure> attributes the actual step (and its macro call-site)."
  [scenario status]
  (first (filter #(and (= status (:status %)) (not (synthetic? %)))
                 (:steps scenario))))

(defn- macro-attribution
  "When the failing step is an expanded macro child, name BOTH the authored
   macro call (key + call-site feature line) AND the child (index, text) —
   the provenance guard the 0.6 macro rewrite must keep green (AC6)."
  [step counts]
  (when (expanded-child? step)
    (let [macro (get-in step [:step :step/macro])
          key (:key macro)
          n (inc (or (:index macro) 0))
          m (child-total macro counts)
          call-line (get-in macro [:call-site :line])
          child-text (get-in step [:step :step/text])]
      (str " [via macro '" key "' called at feature line " call-line
           ", step " n "/" (or m "?") ": " child-text "]"))))

(defn- failure-message [failing-step counts]
  (let [text (get-in failing-step [:step :step/text])
        err (:error failing-step)
        msg (:message err)]
    (str (clean text)
         (when msg (str " -- " (clean msg)))
         (clean (macro-attribution failing-step counts)))))

(defn- scenario-error-message
  "Message for a scenario-level :error (the infrastructure-failure family,
   sl-esq/sl-7c7i: hook throw, capability provisioning, capture).
   Hook-attributed errors keep the dual attribution (hook name +
   registration home + @hook= tag file:line); other family members render
   their own message verbatim."
  [err]
  (let [ts (:tag-source err)]
    (str (when (:hook err) (str "hook '" (:hook err) "' -- "))
         (clean (:message err))
         (when-let [reg (:path (:registration err))]
           (str " [registered at " reg "]"))
         (when (and ts (:file ts))
           (str " [tagged at " (:file ts) ":" (:line ts) "]")))))

(declare testcase-verdict-outcome)

(defn- testcase-outcome
  "Return the outcome child element for a scenario testcase, or nil for a pass.
   :error when the failing step carried an :exception-class, else :failure;
   pending mirrors the exit code via allow-pending? (D2). `counts` is the
   macro N/M lookup (may be {} when only the outcome tag is needed).
   Scenario :error (the infrastructure-failure family, sl-esq/sl-7c7i:
   hook throw, capability provisioning, capture) renders <error>
   with the error's type as the type attribute, reading the
   SCENARIO-level :error map.

   Error class (sl-kowi): the class travels as a grep-able message prefix
   — `[unobserved] ` on an observation-class scenario error, `[SUT error] `
   on a failed step classed :sut. The type attribute keeps the error type;
   the envelope carries the key structurally."
  [scenario allow-pending? counts]
  (cond
    ;; sl-190x: a @blocked scenario held as claimed — <skipped> with the
    ;; `held:` prefix and what was measured (C2), whatever its status.
    (= :blocked (-> scenario :held :reason))
    (el "skipped" {:message (str "held: " (reporter/blocked-held-phrase (:held scenario)))} nil)

    ;; sl-190x: XPASS — the claim is false; a <failure> carrying the
    ;; imperative (never <error>: nothing in the harness broke).
    (:xpass scenario)
    (el "failure" {:type "xpass" :message (-> scenario :xpass :message)} nil)

    :else (testcase-verdict-outcome scenario allow-pending? counts)))

(defn- qualified-type-name
  "`:step/poll-timeout` → \"step/poll-timeout\"; a bare keyword or symbol →
   its name; any other value (sl-d3ug: a stepdef's own ex-data, where a
   STRING :type is a common idiom) → its printed form. Never throws: the
   report cannot change the exit code."
  [t]
  (if (instance? clojure.lang.Named t)
    (if (namespace t) (str (namespace t) "/" (name t)) (name t))
    (str t)))

(defn- testcase-verdict-outcome
  "`testcase-outcome` for a scenario that ran to an unexcused verdict."
  [scenario allow-pending? counts]
  (case (:status scenario)
    :passed nil
    ;; sl-54jn: <failure> for everything the exit contract calls exit 1 — a
    ;; :failed scenario however its step failed (an :assertion or :sut
    ;; throw, an unclassified throw, an invalid return); <error> is the
    ;; :error arm below, exit 4 (the harness family, :observation). So
    ;; JUnit's failures/errors mirror exit 1/exit 4. Until sl-ne6x/sl-54jn
    ;; a THROWN step was <error> — JUnit's own exception-vs-assertion
    ;; convention, borrowed at sl-40to before the error-class contract
    ;; existed; every ShiftLefter assertion is a throw, so that split
    ;; reported the mechanism, not the verdict. The type attribute names
    ;; the signal (step/poll-timeout) when the throw carried a typed
    ;; ex-data, else the exception class, else the error type.
    :failed (let [fs (first-step-of-status scenario :failed)
                  err (:error fs)
                  etype (or (some-> (get-in err [:data :type]) qualified-type-name)
                            (:exception-class err)
                            (some-> (:type err) name))
                  prefix (when (= :sut (:error/class err)) "[SUT error] ")]
              (el "failure" {:type etype
                             :message (str prefix (failure-message fs counts))} nil))
    :error (let [err (:error scenario)
                 t (:type err)
                 etype (if (nil? t) "hook" (qualified-type-name t)) ; "hook/before-failed"
                 prefix (when (= :observation (:error/class err)) "[unobserved] ")]
             (el "error" {:type etype
                          :message (str prefix (scenario-error-message err))} nil))
    :pending (let [ps (first-step-of-status scenario :pending)
                   text (clean (get-in ps [:step :step/text]))
                   msg (str "pending: " text)]
               (if allow-pending?
                 (el "skipped" {:message msg} nil)
                 (el "failure" {:type "pending" :message msg} nil)))
    ;; :skipped — didn't execute. A scenario the run abort held (sl-617t)
    ;; says so with the 6wh9 `held:` prefix, so a CI reader sees it was
    ;; held, not silently dropped; a non-runnable plan keeps the old line.
    (if-let [held (:held scenario)]
      (el "skipped"
          {:message (if-let [k (:after-step held)]
                      (str "held: aborted after step " k " of "
                           (count (:steps scenario)))
                      "held: aborted before this scenario ran")}
          nil)
      (el "skipped" {:message "scenario not executed"} nil))))

;; -----------------------------------------------------------------------------
;; Name disambiguation — identical outline-row names get ' (example N)'
;; -----------------------------------------------------------------------------

(defn- disambiguate-names
  "Given the pickles of one feature (in plan order), return a vector of
   testcase display names: a name shared by >1 scenario gets a stable
   ' (example N)' suffix (1-based occurrence). :pickle/id never participates."
  [pickles]
  (let [names (map #(or (:pickle/name %) "(unnamed)") pickles)
        dup? (->> names frequencies (keep (fn [[n c]] (when (> c 1) n))) set)]
    (first
     (reduce (fn [[acc seen] nm]
               (if (dup? nm)
                 (let [n (inc (get seen nm 0))]
                   [(conj acc (str nm " (example " n ")")) (assoc seen nm n)])
                 [(conj acc nm) seen]))
             [[] {}]
             names))))

;; -----------------------------------------------------------------------------
;; Envelope -> element tree
;; -----------------------------------------------------------------------------

(defn- relative-path [project-root path]
  (if (and project-root path (str/starts-with? (str path) (str project-root)))
    (let [rel (subs (str path) (count (str project-root)))]
      (str/replace rel #"^[/\\]+" ""))
    path))

(defn- pickle-of [scenario] (get-in scenario [:plan :plan/pickle]))

(defn- testcase-el [scenario display-name project-root allow-pending? artifacts-root]
  (let [pickle (pickle-of scenario)
        classname (:pickle/feature-name pickle)
        file (relative-path project-root (:pickle/source-file pickle))
        line (get-in pickle [:pickle/location :line])
        counts (macro-counts (:steps scenario))
        outcome (testcase-outcome scenario allow-pending? counts)]
    (el "testcase"
        {:name (clean display-name)
         :classname (clean classname)
         :file file
         :line line
         :time (secs (scenario-ms scenario))}
        [outcome
         (el "system-out" {}
             [{:cdata (clean (transcript scenario counts artifacts-root))}])])))

(defn- count-outcomes [scenarios allow-pending?]
  (reduce (fn [acc sc]
            (let [oc (testcase-outcome sc allow-pending? {})
                  tag (:tag oc)]
              (cond-> (update acc :tests inc)
                (= tag "failure") (update :failures inc)
                (= tag "error")   (update :errors inc)
                (= tag "skipped") (update :skipped inc))))
          {:tests 0 :failures 0 :errors 0 :skipped 0}
          scenarios))

(defn- held-testcase-el
  "A scenario held at planning — --hold-unplannable's (sl-6wh9) or a
   @wip/@skip tag's (sl-190x) — never ran, so it renders <skipped> with a
   `held:` message naming why (the CI consumer sees it was held, not
   silently dropped): `held: not plannable (2 undefined, 0 ambiguous
   step(s))` — `, 1 vocabulary error(s): unknown-object` (sl-gsua) and/or
   `, 1 binding error(s): element-has-no-shape` (sl-8ezu) appended when such
   errors held it — `held: @wip`, `held: @skip=flaky-on-ci`."
  [{:keys [scenario feature uri line reason tag undefined ambiguous] :as entry} project-root]
  (el "testcase"
      {:name (clean scenario)
       :classname (clean feature)
       :file (relative-path project-root uri)
       :line line
       :time (secs 0.0)}
      [(el "skipped" {:message (if (= :unplannable reason)
                                 (str "held: not plannable (" undefined
                                      " undefined, " ambiguous " ambiguous step(s)"
                                      (when-let [c (reporter/held-cause-phrase entry)]
                                        (str ", " c))
                                      ")")
                                 (str "held: " tag))}
           nil)]))

;; -----------------------------------------------------------------------------
;; The run's warnings (sl-j2c3, parity rule 4; shape ruled by the Chair
;; 2026-11-18): <system-err> on each FEATURE suite
;; -----------------------------------------------------------------------------

(defn warning-lines
  "The run's config, glossary and tag lints as the lines the console prints
   on stderr for them (`Config warning: … [path]`, `Glossary warning: …`,
   `Tag warning: …`), in that order. `diagnostics` is the map the reporters'
   `on-diagnostics` receives. Empty when the run has no lints."
  [diagnostics]
  (vec
   (concat
    (for [{:keys [message def-site]} (:config-lints diagnostics)]
      (str "Config warning: " message
           (when-let [f (:file def-site)] (str " [" f "]"))))
    (for [{:keys [message]} (:glossary-lints diagnostics)]
      (str "Glossary warning: " message))
    (for [{:keys [message]} (:tag-lints diagnostics)]
      (str "Tag warning: " message)))))

(defn- warnings-el
  "The suite's <system-err>, or nil when the run has no warnings (the
   document is then byte-identical to one built before sl-j2c3). JUnit has
   no run-level slot (<testsuites> holds only suites) and these warnings
   belong to the run, so the same block rides every feature suite; it is
   not put on the derived-denials suite or the crash suite. Standard
   element, in the schema's place: after the testcases."
  [run-ctx]
  (when-let [lines (seq (:warning-lines run-ctx))]
    (el "system-err" {}
        [{:cdata (clean (str (str/join "\n" lines) "\n"))}])))

(defn- testsuite-el [scenarios held run-ctx]
  (let [{:keys [version started-at hostname project-root allow-pending?
                artifacts-root step-delay-ms]} run-ctx
        pickle (pickle-of (first scenarios))
        feature-name (or (:pickle/feature-name pickle) (:feature (first held)))
        names (disambiguate-names (map pickle-of scenarios))
        counts (-> (count-outcomes scenarios allow-pending?)
                   (update :tests + (count held))
                   (update :skipped + (count held)))
        total-ms (reduce + 0.0 (map scenario-ms scenarios))]
    (el "testsuite"
        {:name (clean (str "Feature: " feature-name))
         :tests (:tests counts)
         :failures (:failures counts)
         :errors (:errors counts)
         :skipped (:skipped counts)
         :time (secs total-ms)
         :timestamp started-at
         :hostname hostname}
        (-> [(el "properties" {}
                 (cond-> [(el "property" {:name "shiftlefter.version" :value version} nil)]
                   ;; sl-pc58: a paced run says so — the testcase times
                   ;; are scenario wall clocks, which hold the pauses.
                   ;; Feature suites only: the denials matrix is not paced.
                   step-delay-ms
                   (conj (el "property" {:name "shiftlefter.step-delay-ms"
                                         :value (str step-delay-ms)} nil))))]
            (into (map (fn [sc nm]
                         (testcase-el sc nm project-root allow-pending? artifacts-root))
                       scenarios names))
            (into (map #(held-testcase-el % project-root) held))
            (conj (warnings-el run-ctx))))))

;; -----------------------------------------------------------------------------
;; The derived-denials suite (sl-beaw, S24; R8 for the bounds)
;; -----------------------------------------------------------------------------

(def matrix-suite-name
  "The <testsuite> the derived-denials RECORD renders as (S24): one
   testcase per check and one per session, so a build page shows the
   matrix's verdicts beside the scenarios' — a run that exits 1 on an
   escalation or a failed login is red here too."
  "derived denials")

(defn- outcome-tag [oc] (:tag oc))

(defn- matrix-counts
  "`{:tests :failures :errors :skipped}` over outcome elements (nil = pass)."
  [outcomes]
  (reduce (fn [acc oc]
            (let [tag (outcome-tag oc)]
              (cond-> (update acc :tests inc)
                (= tag "failure") (update :failures inc)
                (= tag "error") (update :errors inc)
                (= tag "skipped") (update :skipped inc))))
          {:tests 0 :failures 0 :errors 0 :skipped 0}
          outcomes))

(defn- matrix-properties
  "The suite's <properties>: the version (every suite), the record's
   status, group and reason, every bounds line as `denials.bounds.<name>`
   (R8: the bounds on every surface), the timing per instance."
  [{:keys [status group reason bounds timing]} version]
  (let [prop (fn [n v] (el "property" {:name n :value (clean (str v))} nil))]
    (-> [(prop "shiftlefter.version" version)
         (prop "denials.status" (name status))
         (prop "denials.group" (or group ""))]
        (cond-> reason (conj (prop "denials.reason" (name reason))))
        (into (for [[n text] (when bounds (result-view/bounds-entries bounds))]
                (prop (str "denials.bounds." n) text)))
        (into (for [[instance tm] (sort-by str timing)
                    [n v] [["settle-ms" (:settle-ms tm)] ["deadline-ms" (:deadline-ms tm)]
                           ["interval-ms" (:interval-ms tm)] ["quiet-ms" (:quiet-ms tm)]]]
                (prop (str "denials.timing." (name instance) "." n) v))))))

(defn- check-case-name [{:keys [page control subject interface revisit]} multi?]
  ;; sl-nh14: the type's namespace is kept (:shop/admin ≠ :blog/admin)
  (str (or control page) " · " (verdict/type-text subject)
       (when multi? (str " · " (verdict/type-text interface)))
       (when revisit " · again")))

(defn- check-outcome
  "nil (a pass), <failure type=verdict>, <error type=\"unobserved\"> or
   <skipped> — vacuous, not reached and not corroborated are skipped with
   the reason (S24). The message is the console's own line for the check:
   what was seen, then the verdict with its marks."
  [{:keys [check verdict vacuous not-corroborated subject interface] :as c} vacuous-by]
  (let [line (str (result-view/seen-text c) " → " (result-view/verdict-text c))
        ;; S21 (sl-tf6n): the record's entry for this session's vacuity
        ;; carries where a lost session was lost; the message says so
        entry (or (first (filter #(and (= subject (:subject %)) (= interface (:interface %))
                                       (= vacuous (:reason %)))
                                 vacuous-by))
                  {:reason vacuous})]
    (case verdict
      :match (cond
               vacuous
               (el "skipped" {:message (str "vacuous: " (result-view/vacuity-entry-text entry) " — " line)} nil)

               (and (= :refusal check) not-corroborated)
               (el "skipped" {:message (str "absent, not corroborated: "
                                            (result-view/not-corroborated-text
                                             [(assoc not-corroborated :element (:control c))])
                                            " — " line)} nil)

               :else nil)
      :unobserved (el "error" {:type "unobserved" :message line} nil)
      :not-reached (el "skipped" {:message line} nil)
      (el "failure" {:type (name verdict) :message line} nil))))

(defn- check-ms [{:keys [seen]}]
  (or (:settled-ms seen) (:looked-for-ms seen) (:elapsed-ms seen) 0))

(defn- session-case-name [{:keys [subject interface]} multi?]
  (str "login · " (verdict/type-text subject) (when (and multi? interface) (str " · " (verdict/type-text interface)))))

(defn- session-outcome
  "A provisioned session passes; a failed login is <failure type=
   \"unprovisioned\"> (exit 1 — the gap S24 names: a wrong password must
   not leave a green file); unprovisionable is <skipped>; a session the
   executor's throw ended is <error type=\"aborted\"> (exit 4)."
  [{:keys [status unprovisioned] :as s}]
  (let [text (result-view/login-result-text s)]
    (case status
      :provisioned nil
      ;; sl-c809 pin P2: a login the app never answered is <error>, exit 4
      :unprovisioned (if (= :observation (:class unprovisioned))
                       (el "error" {:type "unobserved" :message text} nil)
                       (el "failure" {:type "unprovisioned" :message text} nil))
      :aborted (el "error" {:type "aborted" :message text} nil)
      (el "skipped" {:message text} nil))))

(defn matrix-testsuite-el
  "The derived-denials <testsuite> for a record. `:ran`: a testcase per
   session then per check. `:skipped` / `:not-run`: the properties and ONE
   skipped case whose message is the reason text (Tower's pin P2 — a
   build page showing nothing cannot be told from a project with no
   expectations file). `:aborted`: ONE error case. Never called without a
   record, so a project without the file has no suite, byte for byte."
  [{:keys [status sessions checks bounds text result] :as section} run-ctx]
  (let [{:keys [version started-at hostname]} run-ctx
        multi? (> (count (:interfaces bounds)) 1)
        vacuous-by (:vacuous-by result)
        cases (case status
                :ran (-> []
                         (into (for [s sessions]
                                 (let [oc (session-outcome s)]
                                   [oc (el "testcase" {:name (clean (session-case-name s multi?))
                                                       :classname matrix-suite-name
                                                       :time (secs (get-in s [:login :ms]))}
                                           [oc])])))
                         (into (for [c checks]
                                 (let [oc (check-outcome c vacuous-by)]
                                   [oc (el "testcase" {:name (clean (check-case-name c multi?))
                                                       :classname matrix-suite-name
                                                       :time (secs (check-ms c))}
                                           [oc])]))))
                :aborted (let [oc (el "error" {:type "aborted" :message (clean text)} nil)]
                           [[oc (el "testcase" {:name matrix-suite-name :classname matrix-suite-name :time (secs 0)} [oc])]])
                ;; sl-gv9l (a): a :not-run record says so in the words a
                ;; build page shows — the matrix never ran, and why.
                (let [oc (el "skipped" {:message (clean (if (= :not-run status)
                                                          (str "derived denials not run: " text)
                                                          text))} nil)]
                  [[oc (el "testcase" {:name matrix-suite-name :classname matrix-suite-name :time (secs 0)} [oc])]]))
        counts (matrix-counts (map first cases))
        total-ms (reduce + 0.0 (map check-ms checks))]
    (el "testsuite"
        {:name matrix-suite-name
         :tests (:tests counts)
         :failures (:failures counts)
         :errors (:errors counts)
         :skipped (:skipped counts)
         :time (secs total-ms)
         :timestamp started-at
         :hostname hostname}
        (into [(el "properties" {} (matrix-properties section version))]
              (map second cases)))))

(defn- matrix-totals
  "The suite's counts for the root <testsuites>, read back off the element."
  [suite-el]
  (select-keys (:attrs suite-el) [:tests :failures :errors :skipped]))

(def crash-suite-name
  "The synthetic <testsuite> a runner crash appends (sl-8orx). Named so a
   consumer can tell the marker from a feature suite at a glance."
  "sl-crash")

(defn- crash-testsuite-el
  "sl-8orx: the crash marker — ONE synthetic testsuite holding ONE testcase
   whose <error type=\"crash\"> names the exception class, the message and
   the run-id (the same three fields the HTML TOC's :crash record carries,
   so a reader can match the two artifacts), plus — sl-n6io — a `scenario:`
   line naming the crashed scenario (project-relative file:line, like the
   <testcase file=> attribute) when the record carries `:scenario`; a
   crash with no scenario to name renders the three-line body unchanged.
   Appended on the crash path so the invocation file satisfies 'at least
   one failure/error iff the exit is nonzero' beside exit 3 — before it, a
   mid-run crash left a CURRENT, all-green, partial document (the xwwv
   finding)."
  [{:keys [exception-class message run-id scenario in-flight not-started cleanup also-crashed]} run-ctx]
  (let [{:keys [started-at hostname project-root]} run-ctx
        headline (str "Runner crash: " exception-class ": " message)
        scenario-line (when scenario
                        (str "scenario: " (:name scenario)
                             " (" (relative-path project-root (:source-file scenario))
                             ":" (:line scenario) ")\n"))
        ;; sl-vkrq: the scenarios in flight at the crash, each with the
        ;; step it was on (written before any cleanup), and — once the
        ;; epilogue appended them — how each one's cleanup went.
        where (fn [sc] (str (:name sc) " ("
                            (relative-path project-root (:source-file sc))
                            ":" (:line sc) ")"))
        in-flight-lines (map (fn [{:keys [scenario steps step]}]
                               (str "interrupted: " (where scenario)
                                    (if step
                                      (str " at step " (:index step) " of " steps)
                                      " before its first step")
                                    "\n"))
                             in-flight)
        ;; sl-gvuy: every later crash of the run, after the first.
        also-lines (map (fn [{:keys [exception-class message scenario]}]
                          (str "also crashed: " (if scenario (where scenario) "the runner")
                               " — " exception-class ": " message "\n"))
                        also-crashed)
        cleanup-lines (map (fn [{:keys [scenario status]}]
                             (str "cleanup: " (where scenario) " — "
                                  (case status
                                    :cleaned "Afters and capabilities cleaned"
                                    :running "still running at exit"
                                    "cleanup failed")
                                  "\n"))
                           cleanup)
        tail (str "The runner crashed after the scenarios above completed"
                  (when (seq in-flight)
                    (str "; " (count in-flight) " scenario(s) were interrupted at their step"))
                  (if (some? not-started)
                    (str "; " not-started " scenario(s) never started.")
                    "; every later scenario and group never started."))]
    (el "testsuite"
        {:name crash-suite-name
         :tests 1
         :failures 0
         :errors 1
         :skipped 0
         :time (secs 0.0)
         :timestamp started-at
         :hostname hostname}
        [(el "testcase"
             {:name "runner crash"
              :classname crash-suite-name
              :time (secs 0.0)}
             [(el "error" {:type "crash" :message (clean headline)}
                  [{:cdata (clean (str "exception-class: " exception-class "\n"
                                       "message: " message "\n"
                                       "run-id: " run-id "\n"
                                       scenario-line
                                       (apply str also-lines)
                                       (apply str in-flight-lines)
                                       (apply str cleanup-lines)
                                       tail))}])])])))

(def aborted-suite-name
  "The synthetic <testsuite> an aborted run appends (sl-foms)."
  "sl-aborted")

(defn aborted-text
  "The aborted suite's one error message, from the run's `:halted` record
   `{:reason :aborted :after-scenario N}` and the held count. The abort
   keeps no record of which door asked, so it names both, as the
   derived-denials suite does."
  [{:keys [after-scenario group/label]} held-count]
  (str "run aborted: Ctrl-C or sl daemon abort; stopped after scenario " (or after-scenario 0)
       (when label (str " of group \"" label "\""))
       ", " held-count " scenario(s) held"))

(defn- aborted-testsuite-el
  "sl-foms: an aborted run exits 4, so its file carries ONE error — the
   crash suite's shape, the derived-denials suite's word (`aborted`) —
   and never reads 0 failures and 0 errors beside exit 4. `held-count` is
   the scenarios the abort held."
  [halted held-count run-ctx]
  (let [{:keys [started-at hostname]} run-ctx
        text (aborted-text halted held-count)]
    (el "testsuite"
        {:name aborted-suite-name :tests 1 :failures 0 :errors 1 :skipped 0
         :time (secs 0) :timestamp started-at :hostname hostname}
        [(el "testcase" {:name "run aborted" :classname aborted-suite-name :time (secs 0)}
             [(el "error" {:type "aborted" :message (clean text)} nil)])])))

(defn- held-by-abort-count
  "How many scenarios the abort held, across the executed scenarios."
  [scenarios]
  (count (filter #(= :aborted (get-in % [:held :reason])) scenarios)))

(defn build-document
  "Pure: build the JUnit-XML document string from accumulated scenario
   envelopes and the enriched run-ctx. Scenarios are grouped into one
   <testsuite> per feature file, preserving plan order. `held` (sl-6wh9,
   optional) is the run's :held record — each entry renders as a
   <skipped> testcase under its feature file's suite (a suite is created
   for a file with only held scenarios). `crash` (sl-8orx, optional) is the
   runner-crash record {:exception-class :message :run-id}, plus
   `:scenario` when the crash escaped one scenario (sl-io05/sl-n6io): when
   present one synthetic `sl-crash` suite with one <error type=\"crash\">
   testcase is appended and counted in the root totals; nil is
   byte-identical to the no-crash document. `matrix` (sl-beaw, S24) is the
   derived-denials RECORD: when present the `derived denials` suite is
   appended after the feature suites (before the crash suite) and counted
   in the root totals; nil — a project without an expectations file — is
   byte-identical to the document without it."
  ([scenarios run-ctx] (build-document scenarios run-ctx nil nil nil))
  ([scenarios run-ctx held] (build-document scenarios run-ctx held nil nil))
  ([scenarios run-ctx held crash] (build-document scenarios run-ctx held crash nil))
  ([scenarios run-ctx held crash matrix] (build-document scenarios run-ctx held crash matrix nil))
  ([scenarios run-ctx held crash matrix aborted]
   (let [held-by-file (group-by :uri held)
         matrix-suite (when matrix (matrix-testsuite-el matrix run-ctx))
         groups (->> scenarios
                     (group-by #(:pickle/source-file (pickle-of %)))
                     ;; deterministic suite order: first appearance in plan order
                     (sort-by (fn [[_ scs]]
                                (->> scenarios (keep-indexed (fn [i s] (when (identical? s (first scs)) i))) first))))
         executed-files (set (map first groups))
         held-only (->> held-by-file
                        (remove (fn [[file _]] (executed-files file)))
                        (sort-by first))
         totals (reduce (fn [acc [_ scs]]
                          (merge-with + acc (count-outcomes scs (:allow-pending? run-ctx))))
                        {:tests 0 :failures 0 :errors 0 :skipped 0}
                        groups)
         totals (-> totals
                    (update :tests + (count held))
                    (update :skipped + (count held)))
         ;; sl-8orx: the crash marker is one more test and one more error;
         ;; sl-foms: so is the abort's.
         totals (cond-> totals
                  crash (-> (update :tests inc) (update :errors inc))
                  aborted (-> (update :tests inc) (update :errors inc)))
         ;; sl-beaw: the derived-denials suite's cases count too.
         totals (if matrix-suite
                  (merge-with + totals (matrix-totals matrix-suite))
                  totals)
         total-ms (reduce + 0.0 (map scenario-ms scenarios))
         root (el "testsuites"
                  {:name (clean (:project-name run-ctx))
                   :tests (:tests totals)
                   :failures (:failures totals)
                   :errors (:errors totals)
                   :skipped (:skipped totals)
                   :time (secs total-ms)}
                  (concat
                   (map (fn [[file scs]] (testsuite-el scs (get held-by-file file) run-ctx)) groups)
                   (map (fn [[_ hs]] (testsuite-el [] hs run-ctx)) held-only)
                   (when matrix-suite [matrix-suite])
                   (when aborted [(aborted-testsuite-el aborted (held-by-abort-count scenarios) run-ctx)])
                   (when crash [(crash-testsuite-el crash run-ctx)])))]
     (str "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
          (render-node root)
          "\n"))))

;; -----------------------------------------------------------------------------
;; Reporter
;; -----------------------------------------------------------------------------

(defn- hostname []
  (try (.getHostName (java.net.InetAddress/getLocalHost))
       (catch java.net.UnknownHostException _ "localhost")))

(defrecord JUnitReporter [path state]
  reporter/Reporter
  (on-run-start [_this run-ctx]
    ;; Stash the enriched run-ctx (version/timestamp/project) and stamp a
    ;; hostname for XSD validity. Console/EDN ignore run-start.
    ;; In a multi-group run `state` is the invocation-shared atom (sl-xjx0,
    ;; Warden W7) — the FIRST group's ctx wins so timestamp/name don't churn
    ;; across groups.
    (swap! state (fn [s]
                   (cond-> s
                     (nil? (:run-ctx s))
                     (assoc :run-ctx (assoc run-ctx :hostname (hostname))))))
    nil)

  (on-scenario-complete [_this scenario-result]
    (swap! state update :scenarios conj scenario-result)
    nil)

  (on-diagnostics [_this diagnostics]
    ;; JUnit carries results, not planning diagnostics — except the run's
    ;; WARNINGS (sl-j2c3): config, glossary and tag lints, kept as the
    ;; console's stderr lines. Distinct across groups: in a multi-group run
    ;; the state is shared and every group reports the same config lints.
    (when-let [lines (seq (warning-lines diagnostics))]
      (swap! state update :warning-lines
             (fn [seen] (into (or seen []) (remove (set seen)) lines))))
    nil)

  (on-run-end [_this run-summary]
    ;; sl-6wh9: held scenarios (--hold-unplannable; sl-190x's @wip/@skip)
    ;; ride the :run-end payload; accumulate across groups like scenarios
    ;; do. Only the PLANNING holds — the engine's held scenarios are
    ;; already testcases of their own.
    (swap! state update :held (fnil into []) (reporter/planning-held (:held run-summary)))
    ;; sl-beaw: the derived-denials record rides the matrix scope's
    ;; :run-end; in a multi-group run the shared state keeps it for every
    ;; later re-materialization (the crash marker's included).
    (when-let [m (:matrix run-summary)]
      (swap! state assoc :matrix m))
    ;; sl-foms: an aborted run's record, kept for this and every later
    ;; materialization of the shared state.
    (when (= :aborted (get-in run-summary [:halted :reason]))
      (swap! state assoc :aborted (:halted run-summary)))
    ;; Materialize the artifact. A write failure THROWS (invariant 4): a CI
    ;; gate reading this file must never get a silent partial. Atomic
    ;; temp-sibling + rename (sl-luhn): a concurrent reader/writer on the
    ;; fixed path sees last-writer-wins, never a torn file.
    (let [{:keys [scenarios run-ctx held matrix aborted warning-lines]} @state
          xml (build-document scenarios
                              (cond-> run-ctx
                                (seq warning-lines) (assoc :warning-lines warning-lines))
                              held nil matrix aborted)]
      (reporter/write-atomically! path xml)
      nil)))

(defn make-reporter
  "Construct a JUnitReporter. `opts` is {:path <output-path>, :shared-state?}.

   `:shared-state` (sl-xjx0, Warden W7): in a multi-group run every group
   builds its own reporter but the output path is invocation-fixed, so
   per-group private state made each group's :run-end write REPLACE the
   whole document — a red early group vanished behind a green last group
   (breaking the ERRATA invariant: ≥1 failure/error iff exit nonzero).
   The runner passes one invocation-scoped atom for all groups; each
   :run-end write then aggregates every scenario seen so far — the last
   write carries the full invocation. A mid-run crash re-materializes the
   same state with the `sl-crash` marker suite appended (sl-8orx,
   write-crash-marker!), so the partial file is red beside exit 3 instead
   of current-and-green. Absent (single group / direct construction) the
   reporter keeps its own atom, byte-identical to before."
  [opts]
  (->JUnitReporter (:path opts)
                   (or (:shared-state opts)
                       (atom {:scenarios [] :run-ctx nil}))))

(defn write-crash-marker!
  "sl-8orx: materialize the invocation JUnit with the crash marker appended.
   `state` is the invocation-shared atom (sl-xjx0) — every scenario the
   reporters saw before the crash is in it; `crash` is the runner-crash
   record {:exception-class :message :run-id} (+ `:scenario` when one
   scenario crashed, sl-n6io), stored into the state (the record is part
   of the invocation's truth, not a render-time flag) and rendered as the
   `sl-crash` suite. `fallback-run-ctx` covers a crash
   before any group's on-run-start stamped the state's :run-ctx. The write
   rides the same atomic path as on-run-end; a write failure THROWS
   (invariant 4) — the CALLER owns not letting that mask the crash itself."
  ([path state crash fallback-run-ctx] (write-crash-marker! path state crash fallback-run-ctx nil))
  ([path state crash fallback-run-ctx unreported]
   ;; sl-jgnx (b): `unreported` — scenarios that finished before the crash
   ;; but were still held in the plan-order buffer — are testcases too, so
   ;; 'crashed after the scenarios above completed' is true. They are not
   ;; written into the shared state: the buffer is read, never released.
   (let [{:keys [scenarios run-ctx held matrix aborted warning-lines]} (swap! state assoc :crash crash)
         run-ctx (cond-> (or run-ctx (assoc fallback-run-ctx :hostname (hostname)))
                   (seq warning-lines) (assoc :warning-lines warning-lines))]
     (reporter/write-atomically! path (build-document (into (vec scenarios) unreported)
                                                      run-ctx held crash matrix aborted))
     nil)))

(defn write-not-run-marker!
  "sl-gv9l (a): materialize the invocation JUnit with the derived-denials
   suite for a :not-run record — the matrix's setup group never reached
   its scenarios (its :start threw, a planning error, skipped by a halt or
   an abort), so no group's own :run-end could carry it. `state` is the
   invocation-shared atom. Same atomic path; a write failure THROWS
   (invariant 4)."
  [path state not-run fallback-run-ctx]
  (let [{:keys [scenarios run-ctx held matrix crash aborted warning-lines]}
        (swap! state update :matrix #(or % not-run))
        run-ctx (cond-> (or run-ctx (assoc fallback-run-ctx :hostname (hostname)))
                  (seq warning-lines) (assoc :warning-lines warning-lines))]
    (reporter/write-atomically! path (build-document scenarios run-ctx held crash matrix aborted))
    nil))

(defn write-abort-marker!
  "sl-foms: materialize the invocation JUnit with the aborted suite, for an
   abort that landed where no group's own :run-end could carry it (a
   group's :stop, a :start, between groups). `state` is the
   invocation-shared atom; `halted` the invocation's abort record. The
   write rides the same atomic path; a write failure THROWS (invariant 4)."
  [path state halted fallback-run-ctx]
  (let [{:keys [scenarios run-ctx held matrix crash aborted warning-lines]}
        (swap! state update :aborted #(or % halted))
        run-ctx (cond-> (or run-ctx (assoc fallback-run-ctx :hostname (hostname)))
                  (seq warning-lines) (assoc :warning-lines warning-lines))]
    (reporter/write-atomically! path (build-document scenarios run-ctx held crash matrix aborted))
    nil))
