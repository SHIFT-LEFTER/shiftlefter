(ns shiftlefter.docs.errata-test
  "sl-d5c4 — the Errata section of docs/INSTALL-TIERS.md: where the two
   browser backends answer differently BY DESIGN. Held two ways:

   - every entry (`#### sl-xxxx — …` under the Errata heading) has a live
     test that pins the difference, marked `errata sl-xxxx` in an e2e test
     file; and every such marker has an entry — a third by-design
     difference pinned in the live tests without an entry fails here
     (Tower's pin P3);
   - entry one names both backends' readings, the versions it was measured
     on and the three ways out; entry two quotes the WebDriver refusal
     EXACTLY as the backend throws it (read from the source, so a reworded
     refusal breaks the errata, not the reader);
   - the differences table points at each entry; the slice-two docs page
     and the `denials` topic point at the section."
  (:require [babashka.fs :as fs]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]))

(def ^:private page (slurp "docs/INSTALL-TIERS.md"))
(def ^:private heading "### Errata: where the backends answer differently by design")
(def ^:private anchor "#errata-where-the-backends-answer-differently-by-design")

(defn- section
  "The Errata section's text: from its heading to the next `###` heading."
  []
  (let [start (str/index-of page heading)
        _ (assert start "the Errata heading is missing")
        rest-text (subs page (+ start (count heading)))
        end (or (str/index-of rest-text "\n### ") (count rest-text))]
    (subs rest-text 0 end)))

(defn- entries
  "`{bead-id entry-text}` for every `#### sl-xxxx — …` under the heading."
  []
  (let [parts (rest (str/split (section) #"\n#### "))]
    (into {} (for [p parts
                   :let [[_ id] (re-find #"^(sl-[a-z0-9]{4}) — " p)]
                   :when id]
               [id p]))))

(defn- pinned
  "The ids marked `errata sl-xxxx` in the live (e2e) test files."
  []
  (set (for [f (fs/glob "test" "**/*e2e_test.clj")
             id (map second (re-seq #"errata (sl-[a-z0-9]{4})" (slurp (str f))))]
         id)))

(deftest every-entry-has-a-live-pin-and-every-pin-an-entry
  (let [es (entries) ps (pinned)]
    (is (= #{"sl-d5c4" "sl-j4f1" "sl-lam0" "sl-zpau" "sl-dopi" "sl-gtqw"} (set (keys es))) "the six entries of this release (sl-wft1 dropped at sl-xdkx: the backends agree)")
    (is (= (set (keys es)) ps)
        (str "entries without a pin: " (pr-str (remove ps (keys es)))
             "; pins without an entry: " (pr-str (remove (set (keys es)) ps))
             " — a by-design difference pinned in a live test needs its entry under " heading))))

(deftest the-table-points-at-each-entry
  (doseq [id (keys (entries))]
    (is (re-find (re-pattern (str "\\| [^\n]*\\[Errata\\]\\(" anchor "\\), " id " \\|")) page)
        (str "the Backend differences table has a row ending in a link to the Errata and " id))))

(defn- flat
  "The entry's prose with its line wraps folded, so a sentence can be looked
   for whole."
  [e]
  (str/replace e #"\s+" " "))

(deftest entry-one-says-what-each-backend-reads-why-neither-is-wrong-and-the-ways-out
  (let [e (get (entries) "sl-d5c4")
        prose (flat e)]
    (is (some? e))
    (testing "both readings, named"
      (is (str/includes? prose "WebDriver's \"Is Element Enabled\" reads the native HTML state only"))
      (is (str/includes? prose "Playwright's `isEnabled` also counts `aria-disabled=\"true\"`")))
    (testing "the versions it was measured on (pin P2)"
      (is (re-find #"Chrome 157\.0\.8103\.78" prose))
      (is (re-find #"ChromeDriver 156\.0\.8078\.80" prose))
      (is (re-find #"Playwright 1\.50\.0" prose))
      (is (re-find #"Re-measured on Playwright 1\.65\.0" prose))
      (is (str/includes? prose "is the same on 1.65.0 as on 1.50.0") "the re-measurement (sl-h1gl): no change")
      (is (not (str/includes? prose "pending"))))
    (testing "why neither is wrong (pin P1): the native state blocks interaction; aria-disabled informs assistive technology and the control still takes clicks"
      (is (str/includes? prose "The native disabled state blocks interaction"))
      (is (str/includes? prose "the control still takes clicks")))
    (testing "the three ways out, in order of preference"
      (let [i (fn [s] (or (str/index-of prose s) (throw (ex-info (str "missing: " s) {}))))]
        (is (< (i "Change the application") (i "Write a custom step") (i "Test on one backend")))))
    (testing "the measured table"
      (is (str/includes? e "| `<button aria-disabled=\"true\">` | **true** | **false** |"))
      (is (str/includes? e "| a `<button>` inside `<fieldset disabled>` | false | false |")))
    (testing "the pin is named"
      (is (str/includes? e "derived_denials_e2e_test.clj")))))

(deftest entry-two-quotes-the-refusal-as-the-backend-throws-it
  (let [e (get (entries) "sl-j4f1")
        src (slurp "src/shiftlefter/webdriver/etaoin/browser.clj")
        [_ thrown] (re-find #"\(ex-info \"(switch-to-frame! does not support[^\"]*)\"" src)]
    (is (some? e))
    (is (string? thrown) "the backend's refusal is still an ex-info with that message")
    (is (str/includes? e (str "```\n" thrown "\n```")) "the errata quotes the refusal verbatim, in a code block")
    (is (str/includes? e "pruned_member_ops_e2e_test.clj") "the pin is named")
    ;; sl-gtqw: the way out is a raw locator naming ONE iframe — an intent
    ;; element may itself be a handle, so "its own locator" was not enough
    (is (str/includes? e "Address the iframe by a raw locator that names ONE"))
    (is (str/includes? e "errata_selectors_e2e_test.clj") "the second pin is named")))

(deftest entry-three-shows-both-renderings-and-names-its-pin
  (let [e (get (entries) "sl-lam0")]
    (is (some? e))
    (is (str/includes? e "| `console.log('two', 'args', 3)` | `\"two\" \"args\" 3` | `two args 3` |"))
    (is (str/includes? e "| `console.log({a: 1, b: [1, 2]})` | `Object` | `{a: 1, b: Array(2)}` |"))
    (is (str/includes? e "playwright_console_e2e_test.clj"))
    (is (str/includes? e "values-are-written-the-way-each-tool-writes-them"))
    (is (str/includes? (flat e) "log one string per call"))))

(deftest entry-four-says-the-order-is-reconstructed-and-how
  (let [e (get (entries) "sl-zpau")]
    (is (some? e))
    (is (str/includes? e "| Timers, Popup 1, Popup 2 | Timers, Popup 2, Popup 1 | Timers, Popup 1, Popup 2 |"))
    (is (str/includes? (flat e) "promises no order"))
    (is (str/includes? (flat e) "RECONSTRUCTS creation order"))
    (is (str/includes? (flat e) "appended in the reverse of the driver's order"))
    (is (str/includes? (flat e) "goes red if a driver ever reports otherwise"))
    (is (str/includes? e "windows_frames_e2e_test.clj"))
    (is (str/includes? e "window_order_test.clj"))))

(deftest the-slice-two-docs-point-at-the-section
  (is (str/includes? (slurp "docs/derived-denials-details.md") (str "INSTALL-TIERS.md" anchor))
      "the passage moved to the details page with the exact rules (sl-mgkv)")
  (is (str/includes? (slurp "resources/shiftlefter/agent_docs/denials.md") "`docs/INSTALL-TIERS.md` § Errata"))
  (is (str/includes? (slurp "docs/README.md") (str "(INSTALL-TIERS.md" anchor ")")))
  (testing "the generated builtins reference carries the note on both frames (the verbs glossary's :note)"
    (let [builtins (slurp "resources/shiftlefter/agent_docs/builtins.md")]
      (is (str/includes? builtins "- frame `:disabled` — schema (not a step): S sees O disabled — note: the two browser backends differ on an aria-disabled control"))
      (is (str/includes? builtins "- frame `:enabled` — schema (not a step): S sees O enabled — note: the two browser backends differ"))
      (is (str/includes? builtins "docs/INSTALL-TIERS.md § Errata, sl-d5c4")))))
