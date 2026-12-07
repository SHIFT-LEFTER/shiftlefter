(ns shiftlefter.demo.fixture.hidden-text-e2e-test
  "sl-8d30 (Warden 0.5.8), the live pair: a text read of an element that
   is not rendered answers the same on both backends. WebDriver's Get
   Element Text is the measured reference. Since sl-xdkx the Playwright
   read is that same routine (Selenium's getVisibleText atom), so every
   case here reads the same on both, among them SVG text, a visible child
   of a visibility:hidden parent, and a shown element with a faded
   descendant (it differed until sl-xdkx; its errata entry is gone).
   `SL_HIDDEN_TEXT_PRINT=1` prints the table. Gated like every live test."
  (:require [clojure.test :refer [deftest is testing]]
            [shiftlefter.adapters.etaoin :as eta-adapter]
            [shiftlefter.adapters.playwright :as pw-adapter]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.demo.fixture.handler :as fh]
            [shiftlefter.demo.fixture.hidden-text]
            [shiftlefter.demo.fixture.server :as srv]
            [shiftlefter.examples.e2e-helpers :as h]))

(def ^:private cases ["shown" "none" "under-none" "vis-hidden" "opacity" "partial"
                      "svg" "svgtext" "vis-parent" "shown-child"])

(defn- read-all [create close port]
  (let [r (create {:headless true})
        b (get-in r [:ok :browser])]
    (try
      (bp/open-to! b (str "http://127.0.0.1:" port "/hidden-text"))
      (into {} (for [c cases] [c (bp/get-text b {:q {:id c}})]))
      (finally (close (:ok r))))))

(deftest ^:e2e an-unrendered-elements-text-reads-the-same-on-both-backends
  (if-not (and h/live? h/live-playwright?)
    (is true "skipped — needs both SHIFTLEFTER_LIVE_WEBDRIVER and SHIFTLEFTER_LIVE_PLAYWRIGHT=1")
    (let [{:keys [server port]} (srv/start-server (fh/build-handler {:pages [:hidden-text]}))]
      (try
        (let [wd (read-all eta-adapter/create-browser eta-adapter/close-browser port)
              pw (read-all pw-adapter/create-browser pw-adapter/close-browser port)]
          (when (= "1" (System/getenv "SL_HIDDEN_TEXT_PRINT"))
            (println "| Case | WebDriver | Playwright |")
            (doseq [c cases] (println (str "| " c " | " (pr-str (wd c)) " | " (pr-str (pw c)) " |"))))
          (testing "the control case reads its text on both"
            (is (= "Card declined" (wd "shown") (pw "shown"))))
          (testing "an element that is not shown reads \"\" on both (sl-8d30)"
            (doseq [c ["none" "under-none" "vis-hidden" "opacity"]]
              (is (= "" (wd c) (pw c)) (str c ": WebDriver " (pr-str (wd c)) ", Playwright " (pr-str (pw c))))))
          (testing "SVG text and its svg root read the text on both (sl-xdkx)"
            (doseq [c ["svgtext" "svg"]]
              (is (= "svgtext" (wd c) (pw c)) (str c ": WebDriver " (pr-str (wd c)) ", Playwright " (pr-str (pw c))))))
          (testing "a visible child of a visibility:hidden parent reads its text on both (sl-xdkx)"
            (doseq [c ["shown-child" "vis-parent"]]
              (is (= "shown-child" (wd c) (pw c)) (str c ": WebDriver " (pr-str (wd c)) ", Playwright " (pr-str (pw c))))))
          ;; A SHOWN element with an opacity:0 descendant. It differed while
          ;; Playwright read innerText (WebDriver "Shown", Playwright "Shown
          ;; and faded"); with WebDriver's own routine on both (sl-xdkx) it
          ;; agrees, measured 11-26, so it is no longer an errata entry.
          (testing "a shown element with an opacity:0 child now reads the same on both (sl-xdkx)"
            (is (= "Shown" (wd "partial") (pw "partial")))))
        (finally (srv/stop-server server))))))
