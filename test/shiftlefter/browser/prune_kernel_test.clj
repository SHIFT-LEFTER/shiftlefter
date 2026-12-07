(ns shiftlefter.browser.prune-kernel-test
  "The pruning kernel and its Playwright selector engine, EXECUTED, with no
   browser (sl-x7rw).

   Before this file the kernel's JavaScript ran only in the live suite: the
   unit run asserted its text and counted calls, and never ran a line of it.
   Here node + jsdom (a real DOM: querySelectorAll, XPath, parent walks)
   load the exact strings the adapters send — the :found script, the :current
   count script (both scopes) and the registered engine — and the engine is
   called the way Playwright calls it: `queryAll(root, body)`.

   What it pins: the pruning rule itself; that the wrappers agree with one
   another on every case (one kernel); what a :current member IS when the page
   changes between finding and using (the n-th SURVIVOR, at that moment);
   the error map; and that the selector text Clojure writes is what the
   engine reads.

   What it cannot pin: Playwright itself (registration, `.nth`, waiting,
   navigation, iframes) and a real browser's DOM. Those are live:
   webdriver/current_members_e2e_test.clj.

   Self-skips loudly, like the report smoke whose jsdom install it shares
   (test/report_smoke): node absent, or the one-time `npm ci` failing."
  (:require [babashka.fs :as fs]
            [cheshire.core :as json]
            [clojure.java.shell :as shell]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [shiftlefter.browser.prune :as prune]))

(def ^:private jsdom-dir "test/report_smoke")
(def ^:private runner "test/prune_kernel/run.js")

(defn- sh-safe [& args]
  (try (apply shell/sh args)
       (catch java.io.IOException _ nil)))

(defn- node-available? []
  (let [r (sh-safe "node" "--version")]
    (and r (zero? (:exit r)))))

(defn- jsdom-ready? []
  (or (fs/exists? (fs/path jsdom-dir "node_modules" "jsdom"))
      (let [r (sh-safe "npm" "ci" "--no-audit" "--no-fund" :dir jsdom-dir)]
        (and r (zero? (:exit r))))))

(def ^:private page
  "Three posts. Post 1 quotes a post (the same intent nested in itself: what
   makes a lookup need pruning). Every post has three comments. `data-t`
   labels a node for the assertions."
  (str "<html><body><div id='feed'>"
       (str/join
        (for [i [1 2 3]]
          (str "<article class='post' id='p" i "' data-t='P" i "' data-k='a>>b \"q\"'>"
               "<span class='author' data-t='Author " i "'></span>"
               (when (= 1 i)
                 "<article class='post' id='q1' data-t='Q1'><span class='author' data-t='Quoted 1'></span></article>")
               "<ul>"
               (str/join (for [j [1 2 3]]
                           (str "<li class='comment' data-t='C" i "." j "'>"
                                "<span class='author' data-t='Commenter " i "." j "'>text</span></li>")))
               "</ul></article>")))
       "</div></body></html>"))

(defn- run-steps
  "Evaluate `steps` (JavaScript expressions, see test/prune_kernel/run.js) in
   order against one document; → vector of values, a thrown step as
   {:threw message}."
  [steps]
  (let [dir (fs/create-temp-dir {:prefix "sl-prune-kernel"})
        input (str (fs/path dir "input.json"))]
    (try
      (spit input (json/generate-string
                   {:html page
                    :engine prune/playwright-engine
                    :countScript prune/playwright-count-script
                    :countScriptForDocument prune/playwright-count-script-for-document
                    :pruneScript prune/playwright-prune-script
                    :steps steps}))
      (let [{:keys [exit out err]} (shell/sh "node" (str (fs/absolutize runner)) input)]
        (when-not (zero? exit) (throw (ex-info (str "runner failed: " err) {:exit exit})))
        (mapv (fn [r] (if (contains? r "threw") {:threw (get r "threw")} (get r "value")))
              (json/parse-string out)))
      (finally (fs/delete-tree dir)))))

(defn- js [x] (json/generate-string x))

(defn- loc [m] (prune/script-locator {:q m}))

(defn- body
  "The engine's selector body exactly as the adapter writes it: the text
   after `sl-prune=` of `prune/engine-selector`, as a JavaScript string
   literal."
  [candidate boundaries]
  (let [[c b] (prune/script-args {:q candidate} (mapv (fn [q] {:q q}) boundaries))
        sel (prune/engine-selector c b)]
    (assert (str/starts-with? sel (str prune/engine-name "=")))
    (js (subs sel (inc (count prune/engine-name))))))

(defn- three-ways
  "The same hop through the three Playwright wrappers: the engine's survivors
   (texts), the count script's answer, the :found script's survivors."
  [scope-js candidate boundaries]
  (let [c (js (loc candidate)) b (js (mapv loc boundaries))]
    [(str "all(" scope-js ", " (body candidate boundaries) ")")
     (str "count(" scope-js ", " c ", " b ")")
     (str "found(" scope-js ", " c ", " b ")")]))

(def ^:private post {:css ".post"})
(def ^:private comment-loc {:class "comment"})
(def ^:private author {:css ".author"})

(def ^:private rule-cases
  "[what scope-js candidate boundaries survivors]"
  [["the feed's own posts: the quoted post is set aside"
    "null" post [post] ["P1" "P2" "P3"]]
   ["post 1's author, not the author of the post it quotes"
    "$('#p1')" author [post comment-loc] ["Author 1"]]
   ["the scope never prunes itself: post 1's own quoted post is a member of post 1"
    "$('#p1')" post [post] ["Q1"]]
   ["a second hop: the comments of post 2"
    "$('#p2')" comment-loc [post] ["C2.1" "C2.2" "C2.3"]]
   ["post 1's comments: none are inside the quoted post, all three survive"
    "$('#p1')" comment-loc [post] ["C1.1" "C1.2" "C1.3"]]
   ["no boundaries: nothing to prune, every candidate"
    "null" post [] ["P1" "Q1" "P2" "P3"]]
   ["XPath candidate and XPath boundary"
    "null" {:xpath "//article"} [{:xpath "//article"}] ["P1" "P2" "P3"]]
   ["the // trap: an absolute XPath inside a scope keeps only what is inside it, never the scope"
    "$('#p1')" {:xpath "//article"} [] ["Q1"]]
   ["mixed kinds: a testid-style css candidate under an XPath boundary"
    "null" {:id "q1"} [{:xpath "//article[@id='p1']"}] []]
   ["an XPath that selects text nodes gives no non-elements"
    "null" {:xpath "//span/text()"} [post] []]
   ["a css value holding Playwright's chaining mark and both quotes passes intact"
    "null" {:css "[data-k='a>>b \"q\"']"} [post] ["P1" "P2" "P3"]]
   ["nothing matches"
    "null" {:css ".nope"} [post] []]])

(defn- skipped? []
  (cond
    (not (node-available?))
    (do (println "prune kernel test SKIPPED: node not on PATH — the kernel was not executed")
        true)
    (not (jsdom-ready?))
    (do (println "prune kernel test SKIPPED LOUDLY: npm ci failed in test/report_smoke"
                 "(first run needs the network) — the kernel was not executed")
        true)
    :else false))

(deftest the-pruning-rule-and-the-three-wrappers-agree
  (if (skipped?)
    (is true "skipped: node or jsdom absent")
    (let [results (partition 3 (run-steps (mapcat (fn [[_ s c b _]] (three-ways s c b)) rule-cases)))]
      (doseq [[[what _ _ _ survivors] [engine counted found]] (map vector rule-cases results)]
        (testing what
          (is (= survivors engine) "the engine (:current member resolution)")
          (is (= {"count" (count survivors)} counted) "the :current count script")
          (is (= {"nodes" survivors} found) "the :found script"))))))

(deftest a-current-member-is-the-nth-survivor-at-the-moment-of-use
  (if (skipped?)
    (is true "skipped: node or jsdom absent")
    (let [posts (body post [post])
          authors (body author [post comment-loc])
          second-author (str "nth(engine.queryAll(document, " posts ")[1], " authors ", 0)")
          [before _ shifted _ removed gone first-post none]
          (run-steps
           [second-author
            "document.getElementById('feed').insertAdjacentHTML('afterbegin', \"<article class='post' data-t='P0'><span class='author' data-t='Newcomer'></span></article>\")"
            second-author
            "$('[data-t=P0]').remove(), $('#p2').remove()"
            second-author
            (str "nth(null, " posts ", 2)")
            (str "first(null, " posts ")")
            (str "first(null, " (body {:css ".nope"} [post]) ")")])]
      (is (= "Author 2" before))
      (is (= "Author 1" shifted)
          "a post is added on top: the second member is now post 1 — a real member, never the quoted post")
      (is (= "Author 3" removed)
          "post 2 is removed: the second member is whatever is second now")
      (is (nil? gone) "the list shrank to two: there is no third member (Playwright waits, then reports absence)")
      (is (= "P1" first-post) "query: the first survivor")
      (is (nil? none) "query: null when nothing survives"))))

(deftest a-selector-the-dom-cannot-parse-is-the-same-error-everywhere
  (if (skipped?)
    (is true "skipped: node or jsdom absent")
    (doseq [[what candidate boundaries kind value]
            [["bad css candidate" {:css "::bad(("} [post] "css" "::bad(("]
             ["bad css boundary" post [{:css "::bad(("}] "css" "::bad(("]
             ["bad xpath candidate" {:xpath "//a["} [post] "xpath" "//a["]
             ["bad xpath boundary" post [{:xpath "//a["}] "xpath" "//a["]]]
      (testing what
        (let [[engine counted found] (run-steps (three-ways "null" candidate boundaries))
              error (get counted "error")]
          (is (= kind (get error "kind")))
          (is (= value (get error "value")))
          (is (not (str/blank? (get error "message"))) "the DOM's own message")
          (is (= counted found) "the count script and the :found script return the same map")
          (is (= error (some-> (:threw engine) (str/replace-first #"^sl-prune " "") json/parse-string))
              "the engine can only throw; its message carries the same map"))))))
