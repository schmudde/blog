(ns site.layout
  (:require [hiccup.page :as page]
            [site.utils :refer [rel-me-urls]]))

(def analytics [:script {:data-goatcounter "https://beyondtheframe.goatcounter.com/count"
                         :async true :src "//gc.zgo.at/count.js"}])

(defn extract-image [content]
  (when content
    (when-let [img-tag (re-find #"<img src=\"\/img[\w\d\s\/-]+.[\w\d]+\"" content)]
      (re-find #"\/img[\w\d\s\/-]+.[\w\d]+" img-tag))))

(defn head-template [{:keys [site-title base-url author] :as global-meta}
                     {:keys [title canonical-url content] :as page-meta}]
  [:head
   [:title (if title (str title " | " site-title) site-title)]
   [:meta {:charset "utf-8"}]
   [:meta {:http-equiv "Content-Type" :content "text/html"}]
   [:link {:rel "icon" :href "/favicon.ico" :type "image/x-icon"}]
   [:link {:rel "stylesheet" :href "/css/fontawesome/all.min.css"}]


   [:meta {:name "description" :content (or (:description page-meta) (:description global-meta))}]
   [:meta {:name "viewport" :content "width=device-width, initial-scale=1.0, user-scalable=no"}]
   [:meta {:name "twitter:card" :content "summary_large_image"}]
   [:meta {:name "twitter:creator" :content "@dschmudde"}]
   [:meta {:property "og:url" :content (or canonical-url base-url)}]
   (when canonical-url
     [:link {:rel "canonical" :href canonical-url}])
   [:meta {:property "og:title" :content (or title site-title)}]
   [:meta {:property "og:image" :content (if-let [img-url (extract-image content)]
                                             (str base-url (subs img-url 1)) ; img-url starts with "/"
                                           (str base-url "img/btf-logo.svg"))}]
   [:meta {:property "og:description" :content (or (:description page-meta) (:description global-meta))}]
   (cond ; a page can set its own type; otherwise a post title means article
     (:og-type page-meta) [:meta {:property "og:type" :content (:og-type page-meta)}]
     title (list [:meta {:property "og:type":content "article"}]
                 [:meta {:property "article:author" :content base-url}])
     :else [:meta {:property "og:type":content "website"}])
   [:meta {:name "ahrefs-site-verification" :content "9f4e0e681ebce19d5f7a4a7ddbab899c9fbc893c04144bd69fc950c3ad555dd2"}]
   [:link {:rel "stylesheet" :href "/css/tachyons.min.css"}]
   [:link {:rel "stylesheet" :href "/css/tufte.min.css"}]
   [:link {:rel "stylesheet" :href "/css/btf.css"}]
   [:link {:rel "stylesheet" :href "/css/buttons.css"}]

   ;; Webmention
   [:link {:rel "webmention" :href "https://webmention.io/schmud.de/webmention"}]
   ;; Profiles live on /elsewhere/; rel="me" stays on every page for verification.
   (for [url (rel-me-urls)] [:link {:rel "me" :href url}])
   [:link {:rel "pingback" :href "https://webmention.io/schmud.de/xmlrpc"}]

   ;; IndieAuth
   [:link {:rel "authorization_endpoint" :href "https://indieauth.com/auth"}]
   [:link {:rel "token_endpoint" :href "https://tokens.indieauth.com/token"}]

   ;; To use Aperture as your Microsub endpoint. Then use Monocle.p3k.io as a reader.
   [:link {:rel "microsub" :href "https://aperture.p3k.io/microsub/560"}]

   [:link {:rel "alternate" :type "application/rss+xml" :title "Beyond the Frame" :href "/feed.rss"}]


   ;; Convert Kit "Grove Form"
   #_[:script {:data-uid "3053fcf85a" :src "https://schmudde.ck.page/3053fcf85a/index.js" :async "async"}]


   ;; Twitter
   #_[:script {:src "/js/twitter-website-tag-code-snippet.js"}]

   ;; Meta Pixel Code
   [:script "!function(f,b,e,v,n,t,s) {if(f.fbq)return;n=f.fbq=function(){n.callMethod?  n.callMethod.apply(n,arguments):n.queue.push(arguments)}; if(!f._fbq)f._fbq=n;n.push=n;n.loaded=!0;n.version='2.0'; n.queue=[];t=b.createElement(e);t.async=!0; t.src=v;s=b.getElementsByTagName(e)[0]; s.parentNode.insertBefore(t,s)}(window, document,'script', 'https://connect.facebook.net/en_US/fbevents.js'); fbq('init', '1820088315689690'); fbq('track', 'PageView');"]
   [:noscript [:img {:height 1 :width 1 :style "display:none" :src "https://www.facebook.com/tr?id=1820088315689690&ev=PageView&noscript=1"}]]

   ;; Reddit Pixel
   [:script "!function(w,d){if(!w.rdt){var p=w.rdt=function(){p.sendEvent?p.sendEvent.apply(p,arguments):p.callQueue.push(arguments)};p.callQueue=[];var t=d.createElement('script');t.src='https://www.redditstatic.com/ads/pixel.js?pixel_id=a2_k6btba6ofl6y',t.async=!0;var s=d.getElementsByTagName('script')[0];s.parentNode.insertBefore(t,s)}}(window,document);rdt('init','a2_k6btba6ofl6y');rdt('track', 'PageVisit');"]

   ;; Matomo
   [:script
    "var _paq = window._paq = window._paq || [];
  _paq.push(['trackPageView']);
  _paq.push(['enableLinkTracking']);
  (function() {
    var u='https://beyond-the-frame.matomo.cloud/';
    _paq.push(['setTrackerUrl', u+'matomo.php']);
    _paq.push(['setSiteId', '1']);
    var d=document, g=d.createElement('script'), s=d.getElementsByTagName('script')[0];
    g.async=true; g.src='https://cdn.matomo.cloud/beyond-the-frame.matomo.cloud/matomo.js'; s.parentNode.insertBefore(g,s);
  })();"

    ]

   ])


(def avatar-url "https://s.gravatar.com/avatar/4c272d7a0e4b25c5126a93372d8403b6?s=80")

(defn profile-card
  "David's h-card as a byline: photo, name, site, place. The header of /elsewhere/.
  The phone number is listed with Contact on that page; p-tel carries it here."
  []
  [:div.h-card.flex.items-center.mv4
   [:img.u-photo.br-100.mr3.ba.b--black-10 {:src avatar-url :alt "" :style "width:4.5rem;height:4.5rem"}]
   [:div
    [:a.p-name.u-url.u-uid.link.near-black.no-tufte-underline
     {:href "https://schmud.de/" :rel "me" :style "font-size:1.8rem"} "David Schmudde"]
    [:div.mid-gray {:style "font-size:1.2rem"}
     [:span.p-org "Beyond the Frame"] " · "
     [:span.p-locality "Turin"] ", " [:span.p-country-name "Italy"]]
    [:data.p-tel {:value "+1-917-994-1620"}]]])

(defn footer-template []
  [:div
   ;; A small h-card on every page, so posts and the home page keep a representative
   ;; author; the full card and profiles are on /elsewhere/.
   [:p.h-card.f5.mv3
    [:a.u-url.u-uid.link.near-black.no-tufte-underline {:href "https://schmud.de/"}
     [:img.u-photo.br-100.v-mid.mr2 {:src avatar-url :alt "" :style "width:2rem;height:2rem"}]
     [:span.p-name "David Schmudde"]]
    " · " [:a {:href "/elsewhere/"} "Find me elsewhere"]]
      ;; Convert Kit "Powell Form"
   [:script {:data-uid "0fd8364fa2" :src "https://schmudde.kit.com/0fd8364fa2/index.js" :async "async"}]
   ])

(defn header-template [global-meta]
  [:nav {:role "navigation" :itemscope "itemscope" :itemtype "https://schema.org/SiteNavigationElement"}
   [:header {:itemscope "itemscope" :itemtype "https://schema.org/WPHeader"}

    [:div.flex.flex-wrap.pt4
     [:div.flex.flex-column.flex-row-ns.items-center.center.mh0-ns ;; column on small, row on ns
      [:a.link.no-tufte-underline {:href "/"}
       [:div.dn-ns.db [:img.logo.v-mid.w4.h4.pb4 {:src "/img/btf-logo.svg"}]]] ;; hide on ns
      [:div.flex.flex-column.flex-row-l ;; column on small/medium, row on large
       [:ul.list.ma0.pa0.btf-font
        ;; `no-tufte-underline`: https://github.com/edwardtufte/tufte-css/issues/137
        [:li.mr3.di.b [:a.link.dim.no-tufte-underline {:href "/previous-entries.html" :title "Posts in Beyond the Frame"} "Posts"]]
        [:li.mr3.di.b [:a.link.dim.no-tufte-underline {:href "/programs.html" :title "Posts About the Clojure Programming Language"} "Clojure"]]
        [:li.mr3-ns.mr2.di.b [:a.link.dim.no-tufte-underline {:href "/timeline.html" :title "Significant Dates in the History of Information"} "Timeline"]]]

       [:ul.list.ma0.ph0.pt0.pb0-ns.pb4.btf-font
        [:li.di.mr3.btf-font.b [:a.link.dim.no-tufte-underline {:href "/pages/about.html" :title "About"} "About"]]
        [:li.di.mr3.btf-font.b [:a.link.dim.no-tufte-underline {:href "/pages/now.html" :title "Now Page"} "Now"]]
        [:li.di.mr2.btf-font.fw9 [:a.link.dim.no-tufte-underline {:href "/pages/feeds.html" :title "Subscribe"} "Subscribe"]]]]

      [:a.link.no-tufte-underline {:href "/"} ;; inherits row on ns
       [:span.flex.items-center.ph4-ns
        [:div.flex.flex-column-ns.flex-row
         [:span.f1-ns.f2.tr.btf-font "Beyond"]
         [:span.f1-ns.f2.tr.btf-font "&nbsp;the Frame"]]
        [:img.logo.v-mid.pl4.w4-ns.h4-ns.dn.db-ns {:src "/img/btf-logo.svg"}]]]]]]])

(defn body-template
  [global-meta page-meta content]
  (page/html5 {:lang "en" :itemscope "itemscope" :itemtype "http://schema.org/WebPage"}
              (head-template global-meta page-meta)
              [:body
               [:header (header-template global-meta)]
               [:main {:role "main"} content]
               [:footer.pv4.ph3.ph5-ns.tc {:itemscope "itemscope" :itemtype "https://schema.org/WPFooter"}
                (footer-template)]
               analytics]))

(comment

    (clojure.pprint/pprint (head-template global-data post-data)))
