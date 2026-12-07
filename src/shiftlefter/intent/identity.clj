(ns shiftlefter.intent.identity
  "An intent element's declared accessibility identity (`:role` / `:name`,
   sl-37b2) — the pairing docs/LOCATORS.md asks for: find the element by its
   binding, confirm it is still the control you meant by its computed role
   and accessible name, warn when the confirmation misses.

   Declared on the ELEMENT beside `:bindings`, interface-agnostic (iOS and
   Android carry the same pair as traits/label):

       {:intent \"Checkout\"
        :elements {:submit {:bindings {:web {:testid \"checkout.submitOrder\"}}
                            :role \"button\"
                            :name \"Place order\"}}}

   EITHER key suffices (Chair, 2026-10-23): `:role` alone checks the role,
   `:name` alone checks the name, both check both. Validated at load:
   `:role` must be in the closed WAI-ARIA 1.2 concrete role set below;
   `:name` must be a non-blank string.

   The comparison rule (ratified): exact after whitespace normalization;
   MISSING == DIFFERENT — a declared key whose live value is absent (role
   none/generic, empty name) is the same class of finding as a mismatch.
   `compare` is pure and backend-neutral; it never sees a browser.

   JDK-only on purpose, like `intent.shape`: the loader depends on this ns
   and the engine depends on the loader."
  (:require [clojure.string :as str]
            [shiftlefter.text :as text]))

;; -----------------------------------------------------------------------------
;; The closed role set
;; -----------------------------------------------------------------------------

(def aria-roles
  "WAI-ARIA 1.2 concrete roles an author may declare. Abstract roles are
   out (never computed), and so are `generic`, `none` and `presentation`:
   they MEAN 'no role', which is what the absence pair reads as, so a
   declaration of one could never be confirmed. `img` is the canonical
   spelling; Chrome computes `image` for the same role (ARIA 1.3 alias) and
   `canonical-role` folds it."
  (sorted-set
   "alert" "alertdialog" "application" "article" "banner" "blockquote"
   "button" "caption" "cell" "checkbox" "code" "columnheader" "combobox"
   "complementary" "contentinfo" "definition" "deletion" "dialog" "directory"
   "document" "emphasis" "feed" "figure" "form" "grid" "gridcell" "group"
   "heading" "img" "insertion" "link" "list" "listbox" "listitem" "log"
   "main" "marquee" "math" "menu" "menubar" "menuitem" "menuitemcheckbox"
   "menuitemradio" "meter" "navigation" "note" "option" "paragraph"
   "progressbar" "radio" "radiogroup" "region" "row" "rowgroup" "rowheader"
   "scrollbar" "search" "searchbox" "separator" "slider" "spinbutton"
   "status" "strong" "subscript" "superscript" "switch" "tab" "table"
   "tablist" "tabpanel" "term" "textbox" "time" "timer" "toolbar" "tooltip"
   "tree" "treegrid" "treeitem"))

(def ^:private role-aliases
  "Live spellings folded onto the canonical declared spelling."
  {"image" "img"})

(def ^:private no-role
  "Computed roles that mean 'no role' (the absence half of the pair)."
  #{"none" "generic" "presentation" ""})

;; -----------------------------------------------------------------------------
;; Normalization
;; -----------------------------------------------------------------------------

(def ^:private zero-width-re
  "The zero-width characters (sl-azgh (b), J2): zero-width space,
   non-joiner, joiner, word joiner, zero-width no-break space (BOM).
   Invisible, so they never decide identity."
  #"[​‌‍⁠﻿]")

(def ^:private unicode-space-re
  "A run of Unicode White_Space — NBSP, the U+2000 spaces, U+202F, U+3000,
   U+0085, U+2028/9 and ASCII — not ASCII alone (sl-azgh (b))."
  #"(?U)\s+")

(defn normalize-name
  "Whitespace-normalized accessible name, the one normalizer for the
   declared and the live name: zero-width characters dropped, runs of
   Unicode whitespace collapsed to one space, trimmed. nil / blank → nil
   (the absence half of the pair) — a name of only invisible characters
   is blank."
  [s]
  (when (string? s)
    (let [n (-> s
                (str/replace zero-width-re "")
                (str/replace unicode-space-re " ")
                str/trim)]
      (when-not (str/blank? n) n))))

(defn canonical-role
  "A computed role folded to its canonical spelling; nil when it means
   'no role' or is not a string."
  [r]
  (when (string? r)
    (let [r (str/trim r)]
      (when-not (contains? no-role r)
        (get role-aliases r r)))))

;; -----------------------------------------------------------------------------
;; Load-time validation
;; -----------------------------------------------------------------------------

(defn declared?
  "True when `element-def` declares an identity (either key present)."
  [element-def]
  (and (map? element-def)
       (or (contains? element-def :role) (contains? element-def :name))))

(defn validate-declaration
  "Validate the `:role` / `:name` keys of one element definition. Returns
   an error map (`:intent/invalid-role` or `:intent/invalid-name`, with
   `:message`) or nil when clean or undeclared. The loader adds the
   intent, element, path and def-site line."
  [element-def]
  (when (declared? element-def)
    (let [role (:role element-def)
          nm (:name element-def)]
      (cond
        (and (contains? element-def :role)
             (not (and (string? role) (contains? aria-roles role))))
        (let [suggestion (when (string? role)
                           (text/suggest-similar role (vec aria-roles) 2))]
          {:type :intent/invalid-role
           :message (str ":role must be a WAI-ARIA role name, got " (pr-str role)
                         (when suggestion (str " — did you mean " (pr-str suggestion) "?")))
           :role role})

        (and (contains? element-def :name)
             (nil? (normalize-name nm)))
        {:type :intent/invalid-name
         :message (str ":name must be a non-blank string (the control's accessible name), got "
                       (pr-str nm))
         :name nm}))))

(defn declaration
  "The normalized declared pair of a validated element definition:
   `{:role \"button\"}`, `{:name \"Place order\"}` or both; nil when
   undeclared. Stored on the loader's lookup entry as `:identity`."
  [element-def]
  (when (declared? element-def)
    (cond-> {}
      (contains? element-def :role) (assoc :role (:role element-def))
      (contains? element-def :name) (assoc :name (normalize-name (:name element-def))))))

;; -----------------------------------------------------------------------------
;; Read outcomes → findings
;; -----------------------------------------------------------------------------
;;
;; A backend's identity read (IBrowser/computed-identity) answers with ONE of
;; three outcome maps — the three visible outcomes of pin (f), revised:
;;
;;   {:outcome :read :role r :name n}  — both values read live (raw strings)
;;   {:outcome :absent}                 — the target matched nothing right now
;;   {:outcome :unverified :reason s}   — the read could not complete (stale or
;;                                        driver error after the reader's one
;;                                        retry, a bounded snapshot timeout…)
;;
;; `outcome->finding` turns one into a finding or nil (confirmed). An :absent
;; outcome is returned as an :identity/unverified finding tagged
;; `:reason :not-found-at-read`; the step loop lifts that one only when the
;; step then PASSED (the op found what the pre-read did not — the late-render
;; case) and drops it when the op failed with its own error. Never silent,
;; never drift.

(defn- describe
  "`button \"Place order\"` / `no role, no accessible name` for messages."
  [{:keys [role name]} keys-declared]
  (let [parts (cond-> []
                (keys-declared :role) (conj (or role "no role"))
                (keys-declared :name) (conj (if name (pr-str name) "no accessible name")))
        absence? (or (and (keys-declared :role) (nil? role))
                     (and (keys-declared :name) (nil? name)))]
    (str/join (if absence? ", " " ") parts)))

(def not-found-reason
  "The :reason of the unverified finding an :absent pre-read produces."
  :not-found-at-read)

(defn compare-identity
  "Compare a `declared` pair against a `live` computed pair (raw strings,
   folded here) for `ref-str` on `interface`. Returns a finding map or nil
   when every declared key is confirmed.

   `declared`: `{:role :name}` with either or both keys (from `declaration`).
   Finding: `{:type :identity/missing | :identity/drift :ref :interface
   :declared :found :message}` — `:identity/missing` when any declared key
   has no live value (MISSING == DIFFERENT), else `:identity/drift`."
  [ref-str interface declared live]
  (when (and (map? declared) (seq declared))
    (let [keys-declared (set (keys declared))
          found (cond-> {}
                  (keys-declared :role) (assoc :role (canonical-role (:role live)))
                  (keys-declared :name) (assoc :name (normalize-name (:name live))))
          missing? (some (fn [k] (nil? (get found k))) keys-declared)
          drift? (some (fn [k] (and (some? (get found k))
                                    (not= (get declared k) (get found k))))
                       keys-declared)]
      (when (or missing? drift?)
        {:type (if missing? :identity/missing :identity/drift)
         :ref ref-str
         :interface interface
         :declared declared
         :found found
         :message (str ref-str ": declared " (describe declared keys-declared)
                       ", found " (describe found keys-declared))}))))

(defn unverified
  "An :identity/unverified finding for `ref-str` with `reason` (a keyword
   or a short string)."
  [ref-str interface declared reason]
  {:type :identity/unverified
   :ref ref-str
   :interface interface
   :declared declared
   :reason reason
   :message (str ref-str ": identity unverified — "
                 (if (keyword? reason) (name reason) (str reason)))})

(defn outcome->finding
  "One read outcome → a finding map, or nil when confirmed. See the
   outcome contract above. An unrecognized outcome is itself unverified
   (a reader that answers in an unknown shape has not verified anything)."
  [ref-str interface declared outcome]
  (case (:outcome outcome)
    :read (compare-identity ref-str interface declared outcome)
    :absent (unverified ref-str interface declared not-found-reason)
    :unverified (unverified ref-str interface declared (or (:reason outcome) "read failed"))
    (unverified ref-str interface declared (str "unrecognized read outcome " (pr-str outcome)))))

(defn confirmed
  "The record of a confirmed occurrence — kept in the per-step accumulator
   so it supersedes an earlier :absent pre-read of the same ref within the
   step; never lifted onto the step result."
  [ref-str interface]
  {:type :identity/confirmed :ref ref-str :interface interface})

(defn lift-findings
  "The findings a step carries, from the ordered `outcomes` its resolutions
   recorded (`outcome->finding` results and `confirmed` records) and the
   step's final `status`. Per ref the LAST record decides (a verify step
   polls, and only its final poll preceded the op that answered):
   confirmed → nothing; drift/missing → that finding; unverified
   `not-found-at-read` → lifted only when the step PASSED (the op succeeded
   on an element the pre-read did not see), dropped otherwise (the op's
   own error is the truth); any other unverified → lifted. Returns a vector
   in first-seen ref order, or nil when empty."
  [outcomes status]
  (let [last-per-ref (reduce (fn [acc o] (assoc acc (:ref o) o)) {} outcomes)
        order (distinct (map :ref outcomes))]
    (not-empty
     (into []
           (keep (fn [ref]
                   (let [o (last-per-ref ref)]
                     (case (:type o)
                       :identity/confirmed nil
                       :identity/unverified (if (= not-found-reason (:reason o))
                                              (when (= :passed status) o)
                                              o)
                       o))))
           order))))

;; -----------------------------------------------------------------------------
;; Run-level aggregation (the report channel)
;; -----------------------------------------------------------------------------

(defn aggregate-findings
  "Fold the `:identity-findings` of every step of a run into one entry per
   `[ref type reason]`, in first-seen order: `{:type :ref :interface
   :declared :found? :reason? :occurrences :message}` — the EDN summary's
   `:diagnostics :identity-lints` and the console's one-line-per-ref
   stderr channel both read this. `steps` is any seq of step records."
  [steps]
  (let [findings (mapcat :identity-findings steps)
        key-of (juxt :ref :type :reason)]
    (->> findings
         (reduce (fn [[order acc] f]
                   (let [k (key-of f)]
                     (if (contains? acc k)
                       [order (update-in acc [k :occurrences] inc)]
                       [(conj order k)
                        (assoc acc k (-> (select-keys f [:type :ref :interface :declared :found :reason :message])
                                         (assoc :occurrences 1)))])))
                 [[] {}])
         ((fn [[order acc]] (mapv acc order))))))

(defn format-finding
  "One finding as a sentence, no occurrence count:
   `identity drift for Checkout.submit: declared button \"Place order\",
   found button \"Submit order\"`. The step's error message at
   `:identity-drift :error` (sl-9qli); `format-lint` adds the tally's count."
  [{:keys [type message]}]
  (let [verb (case type
               :identity/drift "identity drift"
               :identity/missing "identity missing"
               :identity/unverified "identity unverified"
               "identity")]
    (str verb " for " message)))

(defn format-lint
  "The console's one line for an aggregated entry:
   `identity drift for Checkout.submit: declared button \"Place order\",
   found button \"Submit order\" (3 occurrences)`."
  [{:keys [occurrences] :as entry}]
  (let [n (or occurrences 1)]
    (str (format-finding entry)
         (if (= 1 n) " (1 occurrence)" (str " (" n " occurrences)")))))

(def failure-types
  "The finding types that FAIL a step at `:identity-drift :error`: a drift
   or a missing value (sl-9qli — the read completed and disagreed with the
   declaration), and an unverified read (sl-mons, the Chair 11-21 — a
   person at `:error` asked to be stopped unless the element is shown to be
   the one declared, and a read that could not be made does not show it).
   The `:absent` pre-read's unverified finding (`not-found-reason`) never
   fails: the op's own error is the truth there (`fails-at-error?`)."
  #{:identity/drift :identity/missing :identity/unverified})

(defn fails-at-error?
  "Does `finding` fail the step at `:identity-drift :error`? A failure type,
   except the `:absent` pre-read (`:reason :not-found-at-read`)."
  [finding]
  (and (contains? failure-types (:type finding))
       (not= not-found-reason (:reason finding))))

(defn failure-class
  "The `:error/class` of the failure a finding raises at `:error`: a drift
   or a missing value is `:assertion` (the witness answered; the answer
   missed the declaration); an unverified read is `:observation` (no answer
   existed — a measurement not made, so the scenario reads ERROR and the run
   exits 4, the razor of sl-c809)."
  [finding]
  (if (= :identity/unverified (:type finding)) :observation :assertion))

(defn failure-signal?
  "Is `e` the throw `browser.identity/check!` raises at `:error` for a drift,
   missing or unverified finding? The browser step path's retry predicates admit it
   (the pre-read polls like any other oracle), and the poll wrapper unwraps a
   timeout whose last error is one back into the finding."
  [e]
  (contains? failure-types (:type (ex-data e))))
