(ns site.elsewhere
  (:require [clojure.data.json :as json]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.xml :as xml]
            [site.layout :refer [body-template avatar-url profile-card]]
            [site.time-utils :refer [java-time->full-date-str]]
            [site.utils :refer [format-date obfuscate parse-date-string parse-rfc1123]])
  (:import [java.net URI URLEncoder]
           [java.net.http HttpClient HttpRequest HttpResponse$BodyHandlers]
           [java.time Duration]))

(def data-file "src/site/elsewhere.edn")
(def mastodon-rss "https://merveilles.town/@schmudde.rss")
(def mastodon-url "https://merveilles.town/@schmudde")
;; Same endpoint as the <link rel="webmention"> in site.layout/head-template.
(def webmention-endpoint "https://webmention.io/schmud.de/webmention")

;; Fetching

(defn- http-get
  "Body of a GET to url, or nil on any error or non-200 response (logged)."
  [url]
  (let [where (first (str/split url #"\?"))] ; for logs: never print the token
    (try
      (let [client (-> (HttpClient/newBuilder)
                       (.connectTimeout (Duration/ofSeconds 10))
                       (.followRedirects java.net.http.HttpClient$Redirect/NORMAL)
                       (.build))
            request (-> (HttpRequest/newBuilder (URI. url))
                        (.timeout (Duration/ofSeconds 10))
                        (.header "User-Agent" "schmud.de site build")
                        (.build))
            response (.send client request (HttpResponse$BodyHandlers/ofString))
            status (.statusCode response)]
        (cond
          (= 200 status) (.body response)
          :else (println "elsewhere: HTTP" status "from" where)))
      (catch Exception e
        (println "elsewhere: fetch failed for" where "-" (or (.getMessage e) (class e)))))))

(defn fetch-received
  "Empty without a token."
  []
  (let [token (or (not-empty (System/getenv "WEBMENTION_IO_TOKEN"))
                  (try
                    (some #(second (re-matches #"\s*WEBMENTION_IO_TOKEN\s*=\s*\"?([^\"\s]+)\"?\s*" %))
                          (str/split-lines (slurp ".env")))
                    (catch Exception _ nil)))]
    (if-not token
      (do (println "elsewhere: no WEBMENTION_IO_TOKEN, skipping received webmentions") [])
      (if-let [body (http-get (str "https://webmention.io/api/mentions.jf2?domain=schmud.de"
                                   "&sort-dir=down&per-page=100&token="
                                   (URLEncoder/encode token "UTF-8")))]
        (try (:children (json/read-str body :key-fn keyword))
             (catch Exception e (println "elsewhere: bad webmention.io JSON -" (.getMessage e)) []))
        []))))

(defn fetch-latest-toot
  "The newest post in the Mastodon RSS feed as {:url :html :date}, or nil."
  []
  (when-let [body (http-get mastodon-rss)]
    (try
      (let [child (fn [node tag] (first (filter #(= tag (:tag %)) (:content node))))
            text (fn [node tag] (first (:content (child node tag))))
            root (xml/parse (java.io.ByteArrayInputStream. (.getBytes ^String body "UTF-8")))]
        (when-let [item (child (child root :channel) :item)]
          {:url (text item :link)
           :html (text item :description)
           :date (parse-rfc1123 (text item :pubDate))}))
      (catch Exception e (println "elsewhere: bad Mastodon RSS -" (.getMessage e))))))

;; Reply contexts https://indieweb.org/reply-context

(defonce ^:private fetched-contexts (atom {})) ; id -> context, for builds that don't write

(defn- excerpt
  "s cut at a word boundary to about n characters, with … if shortened."
  [s n]
  (let [s (str/trim (str/replace (or s "") #"\s+" " "))]
    (if (<= (count s) n)
      s
      (str (str/replace (subs s 0 n) #"\s+\S*$" "") "…"))))

(defn fetch-reply-context
  "{:context {...}} for target from XRay, or {:error reason}."
  [target]
  ;; XRay answers 200 even when it can't fetch the target; the reason is in the JSON.
  (let [body (http-get (str "https://xray.p3k.io/parse?url=" (URLEncoder/encode target "UTF-8")))
        parsed (when body (try (json/read-str body :key-fn keyword) (catch Exception _ nil)))
        {:keys [type author published summary content]} (:data parsed)]
    (cond
      (nil? body) {:error "XRay unreachable"}
      (nil? parsed) {:error "bad XRay JSON"}
      (not= 200 (:code parsed 200)) {:error (str "HTTP " (:code parsed))}
      (not= "entry" type) {:error "no h-entry found"}
      :else {:context (into {} (remove (comp str/blank? str val))
                            {:author-name (:name author)
                             :author-url (:url author)
                             ;; Only a photo that actually loads: an h-card can point at
                             ;; an image that's gone (Jeremy Cherfas' returns 404).
                             :author-photo (when-let [photo (:photo author)]
                                             (when (http-get photo) photo))
                             :published published
                             ;; An author's summary is meant to be read whole; only the
                             ;; opening-text fallback gets cut.
                             :excerpt (if (str/blank? summary)
                                        (excerpt (:text content) 280)
                                        (str/trim summary))})})))

(defn- insert-context!
  "Writes :context into the entry with :id id in data-file, after its :id line,
  keeping the rest of the file (comments, formatting) as it is."
  [id context]
  (let [text (slurp data-file)
        marker (str ":id " (pr-str id))
        start (str/index-of text marker)
        line-start (inc (or (str/last-index-of text "\n" start) -1))
        line-end (or (str/index-of text "\n" start) (count text))
        indent (apply str (repeat (- start line-start) " "))
        updated (str (subs text 0 line-end) "\n" indent ":context " (pr-str context) (subs text line-end))
        tmp (java.io.File. (str data-file ".tmp"))]
    (spit tmp updated)
    (java.nio.file.Files/move (.toPath tmp) (.toPath (java.io.File. data-file))
                              (into-array java.nio.file.CopyOption
                                          [java.nio.file.StandardCopyOption/REPLACE_EXISTING
                                           java.nio.file.StandardCopyOption/ATOMIC_MOVE]))))

(defn read-data
  "elsewhere.edn, with any contexts this build fetched but didn't write. Throws on a
  duplicate :id: both notes would write the same /elsewhere/<id>.html."
  []
  (let [data (edn/read-string (slurp data-file))
        fetched @fetched-contexts
        dupes (for [[id n] (frequencies (map :id (:sent data))) :when (> n 1)] id)]
    (when (seq dupes)
      (throw (ex-info (str "elsewhere.edn: duplicate :id " (str/join ", " dupes)
                           ". Give each note its own, e.g. add -2.")
                      {:ids dupes})))
    (update data :sent (partial mapv #(if (or (:context %) (not (fetched (:id %))))
                                        %
                                        (assoc % :context (fetched (:id %))))))))

(defn fill-reply-contexts!
  "Fetches a context for each sent note that has none. write? puts it in elsewhere.edn
  (local builds); otherwise it's only kept for this build (server builds)."
  [write?]
  (doseq [{:keys [id target context]} (:sent (read-data))
          :when (not context)]
    (let [{fetched :context error :error} (fetch-reply-context target)]
      (cond
        error (println "elsewhere: no reply context for" target (str "(" error ")."
                       " Add :context by hand in elsewhere.edn."))
        write? (do (insert-context! id fetched)
                   (println "elsewhere: added reply context for" target))
        :else (swap! fetched-contexts assoc id fetched)))))

;; Shared markup

(defn- time-tag
  "<time> with an mf2 class. s is a date string (EDN, webmention.io) or a java.time date."
  [mf2-class s]
  (when-let [d (if (string? s) (parse-date-string s) s)]
    [:time {:class mf2-class :datetime (if (string? s) s (str d))} (format-date d)]))


(def ^:private excerpt-style {:style "font-size:1.2rem;line-height:1.8rem"})

(defn- section [title & body]
  ;; Less space between sections on phones.
  [:section.mt3.mt5-ns
   [:h2.btf-font.elsewhere-h2 title]
   body])

(defn- empty-note [text] [:p.mid-gray.i text])

(defn webmention-form
  "Lets someone whose site doesn't send webmentions tell me about their response to target."
  [target]
  [:section.mt5
   ;; max-width matches Tufte's text column (section > p is 55%), so the button stays on screen.
   [:form {:action webmention-endpoint :method "post" :style "max-width:55%;min-width:18rem;font-size:1.1rem"}
    [:label.db.mb2 {:for "wm-source"}
     "Have you written a " [:a {:href "https://indieweb.org/responses"} "response"]
     " to this? Let me know the URL:"]
    [:div.flex
     [:input#wm-source.input-reset.ba.b--black-20.pa2.flex-auto.mr2.bg-white
      {:type "url" :name "source" :required true :placeholder "https://"}]
     [:input {:type "hidden" :name "target" :value target}]
     [:input.input-reset.ba.b--black-20.bg-near-white.hover-bg-light-gray.pa2.pointer
      {:type "submit" :value "Send Webmention"}]]]])

;; Sections

(defn profiles-section
  [groups]
  (let [profile-link
        (fn [{:keys [name handle url icon since] :as link}]
          (let [rel (if (contains? link :rel) (:rel link) "me")]
            [:div.flex.items-baseline
               ;; Fixed-width, muted icon column so the handles line up.
             [:i.tc.mid-gray {:class icon :style "width:1.6rem;flex:none;margin-right:0.6rem;font-size:1.1rem"}]
             [:span
              (if (str/starts-with? url "mailto:")
                  ;; A raw string: Hiccup escapes attribute values, which would turn the
                  ;; entity-encoded href into literal "&amp;#109;..." and break the link.
                (str "<a href=\"" (obfuscate url) "\"" (when rel (str " rel=\"" rel "\"")) ">"
                     (obfuscate handle) "</a>")
                [:a {:href url :rel rel} handle])
              ;; One small second line on phones ("on Vimeo · since November 2013"),
              ;; inline on wider screens. See .elsewhere-profile-meta in btf.css.
              [:span.elsewhere-profile-meta
               [:span.mid-gray (if (= name "email") " via " " on ") name]
               (when since
                 [:time.mid-gray {:datetime since :style "font-size:1.1rem"}
                  " · since " (java-time->full-date-str (java.time.YearMonth/parse (subs since 0 7)))])]]]))]
    [:div
     [:p.f4.mid-gray.mt4.lh-copy
      "This list of profiles was generated by "
     ;; The logo stands in for the word; its "y" descender sits below the baseline.
      [:a.no-tufte-underline {:href "https://yorba.co"}
       [:img {:src "/img/yorba-logo.png" :alt "Yorba" :style "height:1.6em;vertical-align:-0.5em"}]]
      "."]
    ;; Tufte body text size; width:auto overrides Tufte's 55% so lines don't wrap.
     [:table.collapse.elsewhere-profiles {:style "width:auto;font-size:1.4rem;line-height:1.9rem"}
      [:tbody
       (for [{:keys [group links]} groups]
                        ;; Table rows on wider screens; on phones the label stacks above its links.
         [:tr.db.dt-row-ns
          [:th.db.dtc-ns.tl.v-top.normal.mid-gray.nowrap.pb1.pb3-ns.pr4-ns
           {:style "font-variant:small-caps;letter-spacing:0.04em"}
           (str/lower-case group)]
          [:td.db.dtc-ns.v-top.pb3 (map profile-link links)]])]]]))

(defn- newsletters-section [newsletters]
  (when (seq newsletters)
    (section "Newsletters I read"
             [:p.f4.mid-gray.mt4.lh-copy
              "This list of newsletters was generated by "
              ;; The logo stands in for the word; its "y" descender sits below the baseline.
              [:a.no-tufte-underline {:href "https://yorba.co"}
               [:img {:src "/img/yorba-logo.png" :alt "Yorba" :style "height:1.6em;vertical-align:-0.5em"}]]
              "."]
             (for [{:keys [name author url frequency synopsis]} newsletters]
                  [:section.pv2
                   [:p.mv1 [:a {:href url} name]]
                   (when synopsis [:p.mv1 synopsis])
                   (when (or author frequency)
                     [:p.f5.mid-gray.mv1.lh-copy (str/join " · " (remove nil? [(when author (str "by " author)) frequency]))])]))))

(defn note-url
  "Absolute permalink of a sent note, for its canonical URL, from :base-url in
  site.base.edn. Send webmentions from this URL, not from /elsewhere/."
  [global-meta id]
  (str (:base-url global-meta) "elsewhere/" id ".html"))

(defn- note-parts
  "The author card, note and In reply to line of a sent note, as siblings so the
  caller can put them straight inside a <section> (Tufte CSS sizes section > p).
  with-context? adds the reply context above the note (note pages only). Exactly
  one element carries u-in-reply-to: the context's h-cite if shown, else the link."
  [{:keys [id date target target-title target-author note context]} & {:keys [with-context?]}]
  (let [show-context? (and with-context? context)
        {:keys [author-name author-url author-photo published excerpt]} context]
    (list
     ;; u-url explicitly: with u-photo present, mf2 parsers ignore the implied URL.
     [:a.p-author.h-card.u-url.dn {:href "https://schmud.de/"}
      [:img.u-photo {:src avatar-url :alt ""}]
      [:span.p-name "David Schmudde"]]
     (when show-context?
       [:blockquote.u-in-reply-to.h-cite.ml0.pl3.bl.bw2.b--light-gray
        [:p.f5.mid-gray.lh-copy.mv1
         (when author-name
           [:a.p-author.h-card.mid-gray {:href (or author-url target)}
            (when author-photo
              [:img.u-photo.br-100.v-mid.mr2 {:src author-photo :alt "" :style "width:1.4rem;height:1.4rem"}])
            [:span.p-name author-name]])
         (when author-name " · ")
         [:a.u-url.p-name.mid-gray {:href target} target-title]
         (when published (list " · " (time-tag "dt-published" published)))]
        ;; Smaller and gray, so the reply below stands out from what it quotes.
        (when excerpt [:p.p-summary.mid-gray.mv2 excerpt-style excerpt])])
     [:p.e-content.p-name.mv1 note]
     [:p.f5.mid-gray.mv1.lh-copy
      "In reply to " [(if show-context? :a :a.u-in-reply-to) {:href target} target-title]
      (when target-author (str " by " target-author))
      ;; Site-relative, so the link also works under boot dev.
      " · " [:a.u-url.mid-gray {:href (str "/elsewhere/" id ".html")} (time-tag "dt-published" date)]])))

(defn received-section
  "Webmentions from other sites, grouped by which of my pages they're about, most
  recently discussed first. titles maps my canonical URLs to page titles."
  [all-mentions titles]
  (let [verbs {"in-reply-to" "replied"
               "like-of" "liked it"
               "repost-of" "reposted it"
               "bookmark-of" "bookmarked it"
               "mention-of" "mentioned it"
               "rsvp" "RSVPed"}
        host (fn [url] (try (str/replace (.getHost (URI. url)) #"^www\." "") (catch Exception _ url)))
        ;; A page title, else the path without .html, else the home page.
        page-label (fn [url]
                     (or (get titles url)
                         (let [path (str/replace (or url "") #"^https?://(www\.)?schmud\.de/?" "")]
                           (if (str/blank? path) "the home page" (str/replace path #"\.html$" "")))))
        ;; Sending a note's webmentions also notifies schmud.de (the note links
        ;; home); those aren't conversations.
        mentions (remove #(= "schmud.de" (host (:url %))) all-mentions)
        by-target (group-by :wm-target mentions)
        targets (distinct (map :wm-target mentions))
        mention-line
        (fn [{:keys [author url wm-property wm-received published content]}]
          (let [{aname :name aphoto :photo aurl :url} author
                text (some-> content :text str/trim not-empty)]
            [:p.h-cite.f5.mid-gray.mv1.lh-copy
             [:a.p-author.h-card.mid-gray {:href (if (str/blank? aurl) url aurl)}
              (when-not (str/blank? aphoto)
                [:img.u-photo.br-100.v-mid.mr2 {:src aphoto :alt "" :loading "lazy" :style "width:1.4rem;height:1.4rem"}])
              [:span.p-name (if (str/blank? aname) (host url) aname)]]
              ;; A named author gets the site too: "schmudde on lobste.rs".
             (when-not (str/blank? aname) (str " on " (host url)))
             " " (get verbs wm-property "mentioned it") " · "
             [:a.u-url.mid-gray {:href url} (time-tag "dt-published" (or published wm-received))]
             (when text
               [:span.db.mid-gray.mv1.e-content excerpt-style (if (> (count text) 280) (str (subs text 0 280) "…") text)])]))]
    (section "Conversations about this site"
     (if (empty? mentions)
       (empty-note "Nothing here right now.")
       (let [page-group (fn [target]
                          [:section.pv2
                           [:p.mv1 [:a {:href target} (page-label target)]]
                           (map mention-line (by-target target))])
             ;; The most recently discussed pages show; the rest fold into a
             ;; <details> toggle (no JavaScript).
             [recent older] (split-at 7 targets)]
         (list
          (map page-group recent)
          (when (seq older)
            [:details
             [:summary.pointer.f5.mid-gray.mt3 (str "Show " (count older) " more")]
             (map page-group older)])))))))

(defn toot-section [toot]
  (section (list [:i.fab.fa-mastodon.mr2 {:aria-hidden "true"}] "Latest on Mastodon")
   (if-not toot
     (empty-note "Nothing here right now.")
     ;; Quoted, with a rule on the left; the date line matches the notes' meta lines.
     [:div.h-cite
      [:blockquote.e-content.ml0.pl3.bl.bw2.b--light-gray (:html toot)]
      [:p.f5.mid-gray.mv1.lh-copy
       [:a.u-url.mid-gray {:href (:url toot)} (time-tag "dt-published" (:date toot))]
       " · " [:a.mid-gray {:href mastodon-url} "More on Mastodon →"]]])))

;; Pages

(defn- note-title [{:keys [target-title]}] (str "Re: " target-title))

(defn render-note
  "The permalink page for one sent note, elsewhere/<id>.html."
  [global-meta {:keys [id note] :as entry}]
  (let [url (note-url global-meta id)
        title (note-title entry)]
    (body-template global-meta
                   {:title title
                    :description note
                    :canonical-url url
                    :og-type "article"}
                   ;; article > section > p, like posts (site.core/article-template),
                   ;; so Tufte CSS gives the same margins.
                   [:article.h-entry {:id id}
                    [:header [:h1.btf-font title]]
                    [:section (note-parts entry :with-context? true)]
                    (webmention-form url)
                    [:section [:p.f5 [:a {:href "/elsewhere/"} "← All conversations elsewhere"]]]])))

(defn render [{global-meta :meta entries :entries}]
  (let [{:keys [profiles newsletters sent]} (read-data)
        page-url (str (:base-url global-meta) "elsewhere/")
        ;; Post titles from perun, plus the note pages and this page, which perun doesn't know.
        titles (-> (into {} (map (juxt :canonical-url :title) entries))
                   (into (map (juxt #(note-url global-meta (:id %)) note-title) sent))
                   (assoc page-url "Elsewhere"))
        ;; One sent note as an h-entry. A <section>, so its paragraphs are
        ;; section > p and get Tufte's text width, like the note pages.
        note-entry (fn [{:keys [id] :as entry}]
                     [:section.h-entry.pv2 {:id id} (note-parts entry)])
        sent-section (section "Conversations I've joined"
                              (if (empty? sent)
                                (empty-note "Nothing yet.")
                                (map note-entry (reverse (sort-by :date sent)))))]
    (body-template global-meta
                   {:title "Elsewhere"
                    :description "Where else to find David Schmudde, and conversations across the IndieWeb."
                    :canonical-url page-url
                    :og-type "website"}
                   [:article
                    [:h1.btf-font "Elsewhere"]
                    (profile-card)
                    (profiles-section profiles)
                    (newsletters-section newsletters)
                    sent-section
                    (received-section (fetch-received) titles)
                    (toot-section (fetch-latest-toot))
                    (webmention-form page-url)])))
