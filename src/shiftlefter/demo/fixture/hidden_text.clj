(ns shiftlefter.demo.fixture.hidden-text
  "Text that is on the page but not shown (sl-8d30): the proof surface for
   a text read of an element that is not rendered. WebDriver's Get Element
   Text answers with the text a person can see; Playwright's `innerText`
   on an element that is not being rendered answered with its text content
   (since sl-xdkx Playwright runs WebDriver's own routine).

   GET /hidden-text renders, each holding the words `Card declined`:
   - `#shown` — a plain paragraph (the control case);
   - `#none` — `display:none`;
   - `#under-none` — a paragraph inside a `display:none` parent;
   - `#vis-hidden` — `visibility:hidden`;
   - `#opacity` — `opacity:0`;
   - `#partial` — a shown paragraph `Shown` with one `opacity:0` child
     `and faded`;
   - `#svg` / `#svgtext` — an svg root and its text element reading
     `svgtext` (sl-xdkx);
   - `#vis-parent` / `#shown-child` — a `visibility:hidden` parent holding a
     `visibility:visible` child reading `shown-child` (sl-xdkx).
   Script-free. Register with `:hidden-text`."
  (:require [shiftlefter.demo.fixture.handler :as handler]
            [shiftlefter.demo.fixture.pages :as pages]))

(def ^:private html
  (str "<!DOCTYPE html>\n<html lang=\"en\"><head><meta charset=\"utf-8\"><title>Hidden text</title></head>\n<body>\n"
       "  <h1 id=\"heading\">Hidden text</h1>\n"
       "  <p id=\"shown\">Card declined</p>\n"
       "  <p id=\"none\" style=\"display:none\">Card declined</p>\n"
       "  <div style=\"display:none\"><p id=\"under-none\">Card declined</p></div>\n"
       "  <p id=\"vis-hidden\" style=\"visibility:hidden\">Card declined</p>\n"
       "  <p id=\"opacity\" style=\"opacity:0\">Card declined</p>\n"
       "  <p id=\"partial\">Shown <span style=\"opacity:0\">and faded</span></p>\n"
       "  <svg id=\"svg\" width=\"200\" height=\"30\"><text id=\"svgtext\" x=\"0\" y=\"20\">svgtext</text></svg>\n"
       "  <div id=\"vis-parent\" style=\"visibility:hidden\"><span id=\"shown-child\" style=\"visibility:visible\">shown-child</span></div>\n"
       "</body>\n</html>\n"))

(pages/defpage :hidden-text
  {:routes [["GET" "/hidden-text" :get-page]]
   :handlers {:get-page (fn [_req _session-atom _users _behaviors & _ctx] (handler/html-response 200 html))}})
