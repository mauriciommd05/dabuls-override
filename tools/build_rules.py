"""Builds declarativeNetRequest rulesets for DABUL's Custos from host lists."""
import json, re, sys, pathlib

SRC = pathlib.Path(sys.argv[1])   # lists dir
OUT = pathlib.Path(sys.argv[2])   # extension dir

# Hand-curated: cams, creator platforms, tubes, AI-porn / NSFW chat, escort.
EXTRA = """
onlyfans.com fansly.com fanvue.com justfor.fans loyalfans.com fancentro.com manyvids.com clips4sale.com
admireme.vip 4based.com unlockd.me fanhouse.app avnstars.com iwantclips.com modelhub.com pornhub.com
chaturbate.com stripchat.com bongacams.com livejasmin.com cam4.com camsoda.com myfreecams.com streamate.com
flirt4free.com imlive.com xlovecam.com camcontacts.com jerkmate.com cams.com sakuralive.com cherry.tv
xvideos.com xnxx.com xhamster.com xhamsterlive.com redtube.com youporn.com tube8.com spankbang.com eporner.com
txxx.com hclips.com porntrex.com beeg.com tnaflix.com drtuber.com sunporno.com motherless.com thisvid.com
hqporner.com daftsex.com porn.com pornone.com xozilla.com noodlemagazine.com rule34.xxx rule34.paheal.net
e621.net nhentai.net hentaihaven.xxx hanime.tv gelbooru.com danbooru.donmai.us sankakucomplex.com f95zone.to
erome.com coomer.su coomer.party kemono.su kemono.party fapello.com thothub.to simpcity.su leakedzone.com
fapopedia.net influencersgonewild.com bunkr.si bunkr.fi scrolller.com redgifs.com gifcandy.net
candy.ai promptchan.ai pornpen.ai nsfw.ai muah.ai ourdream.ai
soulgen.net seduced.ai pornjourney.ai dreamgf.ai 
eros.com tryst.link slixa.com eurogirlsescort.com adultwork.com skokka.com

brazzers.com bangbros.com realitykings.com naughtyamerica.com mofos.com digitalplayground.com vixen.com
tushy.com blacked.com evilangel.com teamskeet.com kink.com puretaboo.com private.com playboy.tv
adultfriendfinder.com fling.com
""".split()

host_re = re.compile(r"^(?:0\.0\.0\.0|127\.0\.0\.1)\s+([a-z0-9.\-_]+)", re.I)
SKIP = {"localhost", "localhost.localdomain", "local", "broadcasthost", "0.0.0.0", "ip6-localhost"}
# Never block these even if a list includes them (mixed-content giants handled by content scripts)
NEVER = {"reddit.com", "twitter.com", "x.com", "google.com", "youtube.com", "tumblr.com", "imgur.com",
         "instagram.com", "facebook.com", "telegram.org", "discord.com", "patreon.com", "wikipedia.org",
         "amazonaws.com", "cloudfront.net", "akamaihd.net", "googleusercontent.com", "blogspot.com",
         # adult *topics* without pornographic images: text, dating, sex education, art
         "literotica.com", "asstr.org", "ashleymadison.com", "janitorai.com", "spicychat.ai", "crushon.ai", "archiveofourown.org",
         "wattpad.com", "scarleteen.com", "plannedparenthood.org", "kinseyinstitute.org", "goaskalice.columbia.edu", "tinder.com",
         "bumble.com", "hinge.co", "grindr.com", "okcupid.com", "deviantart.com", "artstation.com", "wikiart.org"}

domains = set()
for f in SRC.glob("*.txt"):
    for line in f.read_text(errors="ignore").splitlines():
        m = host_re.match(line.strip())
        if m:
            d = m.group(1).lower().strip(".")
            if d.startswith("www."):
                d = d[4:]
            if d not in SKIP and "." in d:
                domains.add(d)
domains.update(EXTRA)

def is_never(d):
    return any(d == n or d.endswith("." + n) for n in NEVER)

domains = {d for d in domains if not is_never(d)}
# Collapse: drop subdomains whose parent is also present (requestDomains matches subdomains)
final = []
for d in sorted(domains, key=lambda x: x.count(".")):
    parts = d.split(".")
    if any(".".join(parts[i:]) in domains for i in range(1, len(parts) - 1)):
        continue
    final.append(d)
final.sort()
print("domains:", len(final))

CHUNK = 2500
rules = []
for i in range(0, len(final), CHUNK):
    rules.append({
        "id": len(rules) + 1, "priority": 1,
        "action": {"type": "redirect", "redirect": {"extensionPath": "/blocked.html?r=adult"}},
        "condition": {"requestDomains": final[i:i + CHUNK], "resourceTypes": ["main_frame", "sub_frame"]},
    })
    # also block sub-resources (embedded players / images) from those domains
    rules.append({
        "id": len(rules) + 1, "priority": 1, "action": {"type": "block"},
        "condition": {"requestDomains": final[i:i + CHUNK],
                      "resourceTypes": ["image", "media", "script", "xmlhttprequest", "object", "other"]},
    })

# Keyword rules — small regexes (Chrome caps regex memory), hostnames are lowercase so case-sensitive is fine
KW_HOST = ["porn", "xxx", "hentai", "xvideo", "xnxx", "xhamster", "redtube", "youporn", "onlyfan", "chaturbate", "camgirl", "camsex",
           "livesex", "sexcam", "sexvid", "sextape", "freesex", "stripchat", "bongacam", "fansly", "rule34", "milf"]
for i in range(0, len(KW_HOST), 3):
    rules.append({"id": len(rules) + 1, "priority": 1,
                  "action": {"type": "redirect", "redirect": {"extensionPath": "/blocked.html?r=adult"}},
                  "condition": {"regexFilter": r"^https?://[^/]*(" + "|".join(KW_HOST[i:i+3]) + ")", "isUrlFilterCaseSensitive": True,
                                "resourceTypes": ["main_frame", "sub_frame"]}})
# Force SafeSearch: allow (prio 3) when param already present, else redirect adding it (prio 1)
safe = [("google", "safe", "active"), ("bing", "adlt", "strict"), ("duckduckgo", "kp", "1")]
for eng, k, v in safe:
    base = r"^https?://(www\.)?" + eng + r"\.[a-z.]+/(search|images|html)"
    rules.append({"id": len(rules) + 1, "priority": 3, "action": {"type": "allow"},
                  "condition": {"regexFilter": base + r".*[?&]" + k + "=" + v, "resourceTypes": ["main_frame"]}})
    rules.append({"id": len(rules) + 1, "priority": 1,
                  "action": {"type": "redirect", "redirect": {"transform": {"queryTransform": {"addOrReplaceParams": [{"key": k, "value": v}]}}}},
                  "condition": {"regexFilter": base, "resourceTypes": ["main_frame"]}})

(OUT / "rules").mkdir(parents=True, exist_ok=True)
(OUT / "rules" / "adult.json").write_text(json.dumps(rules, separators=(",", ":")))
(OUT / "rules" / "domains.txt").write_text("\n".join(final))
print("rules:", len(rules), "bytes:", (OUT / "rules" / "adult.json").stat().st_size)
