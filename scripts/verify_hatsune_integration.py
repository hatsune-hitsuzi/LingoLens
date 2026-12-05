from __future__ import annotations

import json
import os
import sys
from pathlib import Path
from typing import Any


EXTRA_PG_PATH = os.environ.get("LINGOLENS_PG8000_PATH", r"C:\tmp\lingolens_pgdeps")
if EXTRA_PG_PATH and os.path.isdir(EXTRA_PG_PATH):
    sys.path.insert(0, EXTRA_PG_PATH)

SCRIPT_DIR = Path(__file__).resolve().parent
sys.path.insert(0, str(SCRIPT_DIR))

try:
    import pg8000.dbapi as pg
except ImportError as exc:  # pragma: no cover - developer environment hint
    raise SystemExit(
        "pg8000 is required. Install with: python -m pip install --target C:\\tmp\\lingolens_pgdeps pg8000"
    ) from exc

import generate_hatsune_mock_data as seed

PROJECT_ROOT = SCRIPT_DIR.parents[1]
MOBILE_WORD_SCENE_DIR = PROJECT_ROOT / "Lingolens_mobile" / "assets" / "word_scenes"


def connect():
    return pg.connect(
        host=os.environ.get("LINGOLENS_DB_HOST", "hitsuzi.japaneast.cloudapp.azure.com"),
        port=int(os.environ.get("LINGOLENS_DB_PORT", "5432")),
        database=os.environ.get("LINGOLENS_DB_NAME", "lingolens"),
        user=os.environ.get("LINGOLENS_DB_USER", "postgres"),
        password=os.environ.get("LINGOLENS_DB_PASSWORD", "yww.321"),
    )


def check(condition: bool, message: str) -> None:
    if not condition:
        raise AssertionError(message)
    print(f"PASS: {message}")


def payloads_by_lang(payloads_json: str) -> dict[str, dict[str, Any]]:
    payloads = json.loads(payloads_json)
    return {payload["lang"]: payload for payload in payloads}


def mobile_asset_path(image_url: str) -> Path:
    prefix = "asset://word_scenes/"
    if not image_url.startswith(prefix):
        return Path("")
    return MOBILE_WORD_SCENE_DIR / image_url[len(prefix):]


def verify_schema(cur) -> None:
    cur.execute(
        """
        SELECT column_name
        FROM information_schema.columns
        WHERE table_schema = 'public'
          AND table_name = 'word_assets'
        """
    )
    columns = {row[0] for row in cur.fetchall()}
    check("language_payloads" in columns, "word_assets has language_payloads JSON text column")
    check("pronunciation_base_url" in columns, "word_assets stores shared pronunciation_base_url")
    check("pronunciation_url" not in columns, "word_assets does not store absolute pronunciation_url")
    check("asset_image_prompt" not in columns, "word_assets does not store AI prompt text")

    cur.execute("SELECT to_regclass('public.word_asset_localizations'), to_regclass('public.word_asset_translations')")
    old_localization, old_translation = cur.fetchone()
    check(old_localization is None, "old word_asset_localizations table is removed")
    check(old_translation is None, "old word_asset_translations table is removed")

    cur.execute(
        """
        SELECT column_name
        FROM information_schema.columns
        WHERE table_schema = 'public'
          AND table_name = 'memory_palace_words'
        """
    )
    palace_word_columns = {row[0] for row in cur.fetchall()}
    check("ai_image_prompt" not in palace_word_columns, "memory_palace_words does not store AI prompt text")


def verify_word_payloads(cur) -> None:
    cur.execute(
        """
        SELECT id, language_payloads, pronunciation_base_url
        FROM word_assets
        WHERE word_key = 'monitor'
        """
    )
    row = cur.fetchone()
    check(row is not None, "monitor exists as a single conceptual word row")
    _, payloads_json, base_url = row
    payloads = json.loads(payloads_json)
    by_lang = payloads_by_lang(payloads_json)
    check(len(payloads) == 3, "monitor row contains exactly 3 language payloads")
    check(set(by_lang) == {"en", "ja", "zh"}, "monitor payload languages are en, ja, zh")
    for payload in payloads:
        check("phonetic" in payload, f"{payload['lang']} payload uses unified phonetic field")
        check("pinyin" not in payload and "romaji" not in payload, f"{payload['lang']} payload has no pinyin/romaji split keys")
    check(by_lang["en"]["phonetic"].startswith("/"), "English phonetic is saved under phonetic")
    check(by_lang["ja"]["phonetic"] == "monitā", "Japanese romaji is saved under phonetic")
    check(by_lang["zh"]["phonetic"] == "xiǎn shì qì", "Chinese pinyin is saved under phonetic")
    check(base_url == seed.BASE_AUDIO_URL, "pronunciation base URL is stored once on the asset row")
    check(not by_lang["ja"]["pronunciationPath"].startswith("http"), "Japanese payload stores pronunciationPath, not absolute URL")
    check(base_url + by_lang["ja"]["pronunciationPath"] == "https://dict.youdao.com/dictvoice?le=jap&audio=%E3%83%A2%E3%83%8B%E3%82%BF%E3%83%BC&type=3", "Japanese audio URL is dynamically concatenated")


def verify_language_switching(cur) -> None:
    cur.execute(
        """
        SELECT
            COALESCE(target_payload.payload ->> 'word', asset.canonical_word) AS display_word,
            target_payload.payload ->> 'phonetic' AS phonetic,
            target_payload.payload ->> 'example' AS example_sentence,
            COALESCE(asset.pronunciation_base_url, 'https://dict.youdao.com/dictvoice')
                || COALESCE(target_payload.payload ->> 'pronunciationPath', '') AS pronunciation_url
        FROM word_assets asset
        LEFT JOIN LATERAL (
            SELECT item.value AS payload
            FROM jsonb_array_elements(asset.language_payloads::jsonb) AS item(value)
            WHERE item.value ->> 'lang' = CASE
                WHEN lower(coalesce(%s, 'en')) LIKE 'zh%%' THEN 'zh'
                WHEN lower(coalesce(%s, 'en')) LIKE 'ja%%' THEN 'ja'
                ELSE 'en'
            END
            LIMIT 1
        ) target_payload ON TRUE
        WHERE asset.word_key = 'monitor'
        """,
        ("ja", "ja"),
    )
    ja_row = cur.fetchone()
    check(ja_row[0] == "モニター", "lang=ja extracts Japanese word")
    check(ja_row[1] == "monitā", "lang=ja extracts Japanese romaji via phonetic")
    check("モニター" in ja_row[2], "lang=ja extracts Japanese example")
    check("le=jap" in ja_row[3], "lang=ja returns Japanese dictvoice URL")

    cur.execute(
        """
        SELECT
            COALESCE(target_payload.payload ->> 'word', asset.canonical_word) AS display_word,
            target_payload.payload ->> 'phonetic' AS phonetic,
            target_payload.payload ->> 'example' AS example_sentence,
            COALESCE(asset.pronunciation_base_url, 'https://dict.youdao.com/dictvoice')
                || COALESCE(target_payload.payload ->> 'pronunciationPath', '') AS pronunciation_url
        FROM word_assets asset
        LEFT JOIN LATERAL (
            SELECT item.value AS payload
            FROM jsonb_array_elements(asset.language_payloads::jsonb) AS item(value)
            WHERE item.value ->> 'lang' = CASE
                WHEN lower(coalesce(%s, 'en')) LIKE 'zh%%' THEN 'zh'
                WHEN lower(coalesce(%s, 'en')) LIKE 'ja%%' THEN 'ja'
                ELSE 'en'
            END
            LIMIT 1
        ) target_payload ON TRUE
        WHERE asset.word_key = 'monitor'
        """,
        ("en", "en"),
    )
    en_row = cur.fetchone()
    check(en_row[0] == "monitor", "lang=en extracts English word")
    check(en_row[1].startswith("/"), "lang=en extracts English phonetic")
    check("monitor" in en_row[2].lower(), "lang=en extracts English example")
    check("audio=monitor" in en_row[3], "lang=en returns English dictvoice URL")


def verify_hatsune_data(cur) -> None:
    cur.execute("SELECT id FROM users WHERE nickname = %s", (seed.USER_NICKNAME,))
    row = cur.fetchone()
    check(row is not None, "hatsune user exists")
    user_pk_id = row[0]

    cur.execute("SELECT COUNT(1) FROM word_assets WHERE asset_source = 'hatsune_mock'")
    word_count = cur.fetchone()[0]
    check(word_count >= 30, "hatsune mock has 30+ core word assets")

    cur.execute("SELECT id, word_count FROM memory_palaces WHERE user_pk_id = %s ORDER BY id", (user_pk_id,))
    palaces = cur.fetchall()
    check(len(palaces) == 5, "hatsune owns exactly 5 memory palaces")

    cur.execute(
        """
        SELECT palace_id, COUNT(1)
        FROM memory_palace_words
        WHERE user_pk_id = %s
        GROUP BY palace_id
        ORDER BY palace_id
        """,
        (user_pk_id,),
    )
    slot_counts = cur.fetchall()
    check(len(slot_counts) == 5, "every hatsune palace has slot rows")
    for palace_id, slot_count in slot_counts:
        check(5 <= slot_count <= 7, f"palace {palace_id} has 5-7 slots")
    total_slots = sum(slot_count for _, slot_count in slot_counts)
    check(total_slots == 30, "hatsune palaces contain exactly 30 mocked slots")
    for palace_id, recorded_word_count in palaces:
        actual_count = next(count for slot_palace_id, count in slot_counts if slot_palace_id == palace_id)
        check(recorded_word_count == actual_count, f"palace {palace_id} word_count matches slot count")

    cur.execute(
        """
        SELECT
            word.id,
            word.source_image_url,
            word.image_optimized,
            word.image_upload_provider,
            asset.language_payloads
        FROM memory_palace_words word
        JOIN word_assets asset ON asset.id = word.word_asset_id
        WHERE word.user_pk_id = %s
        """,
        (user_pk_id,),
    )
    rows = cur.fetchall()
    check(len(rows) == 30, "slot detail query returns 30 rows")
    for row in rows:
        slot_id, image_url, image_optimized, image_upload_provider, payloads_json = row
        by_lang = payloads_by_lang(payloads_json)
        check(image_url.startswith("asset://word_scenes/"), f"slot {slot_id} uses generated mobile asset URL")
        check(image_optimized is True, f"slot {slot_id} marks optimized image")
        check(image_upload_provider == "ai-generated", f"slot {slot_id} records generated image provider")
        check(mobile_asset_path(image_url).exists(), f"slot {slot_id} generated image file exists in mobile assets")
        check(set(by_lang) == {"en", "ja", "zh"}, f"slot {slot_id} links to trilingual word asset")

    cur.execute("SELECT COUNT(1) FROM ar_scan_words WHERE user_pk_id = %s", (user_pk_id,))
    scan_count = cur.fetchone()[0]
    check(scan_count == 30, "hatsune AR scan wordbook has 30 rows mapped by word asset id")


def main() -> None:
    conn = connect()
    try:
        cur = conn.cursor()
        verify_schema(cur)
        verify_word_payloads(cur)
        verify_language_switching(cur)
        verify_hatsune_data(cur)
        print("ALL CHECKS PASSED")
    finally:
        conn.close()


if __name__ == "__main__":
    main()
