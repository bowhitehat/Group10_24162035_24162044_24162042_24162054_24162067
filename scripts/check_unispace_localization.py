"""Validate UniSpace localization coverage, placeholders and rendered palette pairs.
Run with: python scripts/check_unispace_localization.py
"""
from pathlib import Path
import re
import xml.etree.ElementTree as ET
ROOT = Path(__file__).resolve().parents[1]
RES = ROOT / "app/src/main/res"
def strings(locale):
    return {e.attrib["name"]: "".join(e.itertext()).strip('"') for p in (RES/locale).glob("*.xml")
            for e in ET.parse(p).getroot() if e.tag == "string"}
def colors(locale):
    return {e.attrib["name"]: e.text for p in (RES/locale).glob("*.xml")
            for e in ET.parse(p).getroot() if e.tag == "color"}
def luminance(hex_color):
    rgb = [int(hex_color[i:i+2], 16) / 255 for i in (1,3,5)]
    linear = [c/12.92 if c <= .04045 else ((c+.055)/1.055)**2.4 for c in rgb]
    return sum(c*w for c,w in zip(linear, (.2126,.7152,.0722)))
def contrast(a,b):
    hi,lo=sorted((luminance(a),luminance(b)),reverse=True)
    return (hi+.05)/(lo+.05)
def main():
    vi,en=strings("values"),strings("values-en")
    keys={k for k in vi if k.startswith("us_")}
    assert keys <= en.keys(), f"Missing English: {keys-en.keys()}"
    assert {k for k in en if k.startswith("us_")} == keys, "Orphan English resources"
    for key in keys:
        assert en[key].strip(), f"Empty translation: {key}"
        placeholder=lambda value: sorted(re.findall(r"%\d+\$[dsf]",value))
        assert placeholder(vi[key])==placeholder(en[key]), f"Placeholder mismatch: {key}"
    # Check source tokens, excluding comments and character literals; protocol/user data are untouched.
    source=ROOT/"app/src/main/java/vn/edu/course/helloworld"
    token=re.compile(r'//[^\n]*|/\*[\s\S]*?\*/|\'(?:[^\'\\]|\\.)*\'|"(?:[^"\\]|\\.)*"')
    for name in ("UniSpaceActivity.java","UniSpaceApi.java","UniSpaceText.java","UniSpaceViews.java","UniSpaceNavigation.java","UniSpaceViewModel.java","UniSpaceCommand.java","UniSpaceRepository.java"):
        for match in token.finditer((source/name).read_text(encoding="utf-8")):
            text=match.group()
            if text.startswith('"'):
                assert not any(ord(c)>127 and c.isalpha() for c in text), f"Hardcoded Vietnamese: {name}: {text}"
    backend_codes = set()
    for service in (ROOT/"backend/src/services").glob("space*.js"):
        backend_codes.update(re.findall(r",\s*[1-5]\d\d,\s*'([A-Z_]+)'", service.read_text(encoding="utf-8")))
    handled = set(re.findall(r'case "([A-Z_]+)":', (source/"UniSpaceText.java").read_text(encoding="utf-8")))
    assert backend_codes <= handled, f"Unmapped server errors: {backend_codes-handled}"
    android="{http://schemas.android.com/apk/res/android}"
    for node in (node for path in [RES/"layout/activity_uni_space.xml", *sorted((RES/"layout").glob("item_us_*.xml"))] for node in ET.parse(path).iter()):
        for attr in ("text","hint","contentDescription"):
            value=node.get(android+attr,"")
            assert not value or value.startswith("@string/"), f"Hardcoded XML {attr}: {value}"
    pairs=[(f"us_{fg}",f"us_{bg}") for fg in ("text","muted") for bg in ("background","panel","surface","raised")]
    pairs += [("us_on_accent","us_accent"),("us_accent_text","us_surface"),("us_accent_text","us_panel"), ("us_accent_text","us_raised"),
              ("us_danger","us_danger_surface"),("us_danger","us_raised")]
    base=colors("values")
    for mode,palette in (("light",base),("dark",{**base,**colors("values-night")})):
        ratios=[]
        for fg,bg in pairs:
            ratio=contrast(palette[fg],palette[bg]);ratios.append(ratio)
            assert ratio>=4.5, f"{mode} {fg}/{bg}: {ratio:.2f}:1 < 4.5:1"
        print(f"{mode}: {len(pairs)} text/background pairs, minimum {min(ratios):.2f}:1")
    print(f"PASS: {len(keys)} Vietnamese/English resources; placeholders and UI coverage match")
if __name__=="__main__":
    main()
