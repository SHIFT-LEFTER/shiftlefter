(ns setup
  "Test orchestration for the parametric-regions demo.

   Stands up the fixture server with the :regions page family on a fixed
   port so shiftlefter.edn's :base-url is stable. No custom adapter registry —
   the default :web (Etaoin) adapter drives a real browser.

   Two groups. The example proper is features/. The counterexample group is
   a planning error BY DESIGN (it navigates straight to a parametric region)
   and is only ever planned: `clj -M:demo` selects sl/features/, so the
   counterexample never runs there; `clj -M:counterexample` dry-runs it, and a
   dry run never calls :start."
  (:require [org.httpkit.server :as http]
            [shiftlefter.demo.fixture.handler :as fh]
            ;; Side-effect: registers the :regions page family.
            [shiftlefter.demo.fixture.regions]))

(def ^:private port 9093)

(defn- start-regions
  [_config]
  (let [handler (fh/build-handler {:pages [:regions]})
        stop!   (http/run-server handler {:ip "127.0.0.1" :port port})]
    {:stop (fn [] (stop! :timeout 100))}))

(def setups
  [{:label    "parametric-regions"
    :start    start-regions
    :features ["features/regions.feature"]}
   {:label    "counterexample"
    :start    start-regions
    :features ["counterexample/navigate-to-item.feature"]}])
