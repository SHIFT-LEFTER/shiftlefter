(ns shiftlefter.demo.fixture.frames
  "Nested frames for the fixture server (sl-zpau): the proof surface for
   frame switching that really switches on both backends.

   GET /frames renders `#top` (\"Top\") and an <iframe id=\"outer\"> whose
   document, GET /frames/outer, renders `#middle` (\"Outer\") and an
   <iframe id=\"inner\"> whose document, GET /frames/inner, renders `#deep`
   (\"Inner\"). The outer document also holds a Pay button (role button,
   name \"Pay\"; a click appends `#paid`), for identity inside a frame
   (sl-y8u0). Same origin throughout. A step inside `outer` must not see
   `#top`; a switch to `inner` made from inside `outer` goes one level
   deeper; the main frame sees `#top` again and not `#deep`.

   sl-eo0v (a), the frame after a navigation: GET /frames/checkout renders
   `#checkout` (\"Checkout\") and an <iframe id=\"payment\">
   whose document, GET /frames/payment, holds `#pay-now` (a link with
   target=_top to /frames/confirmation: the submit navigates the WHOLE
   page) and `#next-step` (a link to /frames/payment-2 inside the frame,
   which renders `#step-two`) and `#leave` (a button that takes its own
   iframe off the parent page by script, no navigation) and
   `#pay-by-script` (a button whose script sets top.location to
   /frames/confirmation: the page-caused navigation by script, sl-scrc). GET
   /frames/confirmation renders
   `#confirmation` (\"Confirmation\"). Register with `:frames`."
  (:require [shiftlefter.demo.fixture.handler :as handler]
            [shiftlefter.demo.fixture.pages :as pages]))

(defn- page [title body]
  (str "<!DOCTYPE html>\n<html lang=\"en\"><head><meta charset=\"utf-8\"><title>" title
       "</title></head>\n<body>\n" body "\n</body>\n</html>\n"))

(def ^:private top-html
  (page "Frames"
        (str "  <h1 id=\"top\" data-testid=\"top\">Top</h1>\n"
             "  <iframe id=\"outer\" title=\"Outer frame\" src=\"/frames/outer\" width=\"400\" height=\"200\"></iframe>")))

(def ^:private outer-html
  (page "Outer"
        (str "  <p id=\"middle\" data-testid=\"middle\">Outer</p>\n"
             ;; sl-y8u0: a control with a role and a name inside a frame, for
             ;; the declared-identity read; a click shows #paid.
             "  <button type=\"button\" data-testid=\"pay\" onclick=\"var p=document.createElement('p');p.id='paid';p.textContent='Paid';document.body.appendChild(p)\">Pay</button>\n"
             "  <iframe id=\"inner\" title=\"Inner frame\" src=\"/frames/inner\" width=\"300\" height=\"80\"></iframe>")))

(def ^:private inner-html
  (page "Inner" "  <p id=\"deep\" data-testid=\"deep\">Inner</p>"))

(def ^:private checkout-html
  (page "Checkout"
        (str "  <h1 id=\"checkout\" data-testid=\"checkout\">Checkout</h1>\n"
             "  <iframe id=\"payment\" title=\"Payment\" src=\"/frames/payment\" width=\"400\" height=\"200\"></iframe>")))

(def ^:private payment-html
  (page "Payment"
        (str "  <p id=\"card\">Card</p>\n"
             "  <a id=\"pay-now\" href=\"/frames/confirmation\" target=\"_top\">Pay now</a>\n"
             "  <a id=\"next-step\" href=\"/frames/payment-2\">Next step</a>\n"
             "  <button type=\"button\" id=\"leave\""
             " onclick=\"window.parent.document.getElementById('payment').remove()\">Leave</button>\n"
             ;; sl-scrc: a script, not a link, navigates the whole page
             "  <button type=\"button\" id=\"pay-by-script\""
             " onclick=\"window.top.location.href='/frames/confirmation'\">Pay by script</button>")))

(def ^:private payment-2-html
  (page "Payment, step two" "  <p id=\"step-two\">Step two</p>"))

(def ^:private confirmation-html
  (page "Confirmation" "  <h1 id=\"confirmation\" data-testid=\"confirmation\">Confirmation</h1>"))

(defn- html [body] (fn [_req _session-atom _users _behaviors & _ctx] (handler/html-response 200 body)))

(pages/defpage :frames
  {:routes [["GET" "/frames" :get-top]
            ["GET" "/frames/outer" :get-outer]
            ["GET" "/frames/inner" :get-inner]
            ["GET" "/frames/checkout" :get-checkout]
            ["GET" "/frames/payment" :get-payment]
            ["GET" "/frames/payment-2" :get-payment-2]
            ["GET" "/frames/confirmation" :get-confirmation]]
   :handlers {:get-top (fn [_req _session-atom _users _behaviors & _ctx] (handler/html-response 200 top-html))
              :get-outer (fn [_req _session-atom _users _behaviors & _ctx] (handler/html-response 200 outer-html))
              :get-inner (fn [_req _session-atom _users _behaviors & _ctx] (handler/html-response 200 inner-html))
              :get-checkout (html checkout-html)
              :get-payment (html payment-html)
              :get-payment-2 (html payment-2-html)
              :get-confirmation (html confirmation-html)}})
