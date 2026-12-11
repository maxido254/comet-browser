package com.xdm.app.browser

/**
 * Runs inside YouTube pages before their own scripts: removes the ad parts from the video data YouTube
 * sends (the same idea Brave and uBlock use), hides ad boxes, and skips an ad that still gets through.
 */
object YoutubeAds {
    val origins = setOf("https://www.youtube.com", "https://m.youtube.com", "https://music.youtube.com")

    val SCRIPT = """(function(){try{
if(!/(^|\.)youtube\.com$/.test(location.hostname)||window.__cometYt)return;window.__cometYt=1;
var K=['adPlacements','playerAds','adSlots','adBreakHeartbeatParams','adBreakParams'];
function prune(o,d){try{if(!o||typeof o!=='object'||(d||0)>6)return o;if(Array.isArray(o)){o.forEach(function(x){prune(x,(d||0)+1)});return o}
for(var i=0;i<K.length;i++){if(K[i] in o)delete o[K[i]]}if(o.playerResponse)prune(o.playerResponse,(d||0)+1);if(o.response)prune(o.response,(d||0)+1);}catch(e){}return o}
var jp=JSON.parse;JSON.parse=function(){return prune(jp.apply(this,arguments))};
var rj=Response.prototype.json;Response.prototype.json=function(){return rj.apply(this,arguments).then(function(v){return prune(v)})};
['ytInitialPlayerResponse','ytInitialData'].forEach(function(n){var v;try{Object.defineProperty(window,n,{configurable:true,get:function(){return v},set:function(x){v=prune(x)}})}catch(e){}});
var css='.ytd-display-ad-renderer,ytd-ad-slot-renderer,ytd-in-feed-ad-layout-renderer,ytd-banner-promo-renderer,ytd-promoted-sparkles-web-renderer,ytd-promoted-video-renderer,#masthead-ad,#player-ads,.ytp-ad-overlay-container,.ytp-ad-text-overlay,ytm-promoted-sparkles-web-renderer,ytm-companion-ad-renderer,.ad-container,ytd-rich-item-renderer:has(ytd-ad-slot-renderer){display:none!important}';
function addCss(){if(document.getElementById('__comet_yt'))return;var s=document.createElement('style');s.id='__comet_yt';s.textContent=css;(document.head||document.documentElement).appendChild(s)}
addCss();document.addEventListener('DOMContentLoaded',addCss);
setInterval(function(){var p=document.querySelector('.html5-video-player');if(!p||!p.classList.contains('ad-showing'))return;
var v=document.querySelector('video.html5-main-video')||document.querySelector('video');if(v&&isFinite(v.duration)&&v.duration>0){v.muted=true;v.currentTime=v.duration}
var b=document.querySelector('.ytp-ad-skip-button,.ytp-skip-ad-button,.ytp-ad-skip-button-modern,.ytp-ad-skip-button-container button');if(b)b.click()},250);
}catch(e){}})();"""
}
