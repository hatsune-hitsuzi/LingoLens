from __future__ import annotations

import argparse
import json
import os
import sys
from pathlib import Path
from typing import Any
from urllib.parse import quote


EXTRA_PG_PATH = os.environ.get("LINGOLENS_PG8000_PATH", r"C:\tmp\lingolens_pgdeps")
if EXTRA_PG_PATH and os.path.isdir(EXTRA_PG_PATH):
    sys.path.insert(0, EXTRA_PG_PATH)

try:
    import pg8000.dbapi as pg
except ImportError as exc:  # pragma: no cover - developer environment hint
    raise SystemExit(
        "pg8000 is required. Install with: python -m pip install --target C:\\tmp\\lingolens_pgdeps pg8000"
    ) from exc


ROOT = Path(__file__).resolve().parents[1]
BASE_AUDIO_URL = "https://dict.youdao.com/dictvoice"
USER_NICKNAME = "hatsune"
MOCK_USER_ID = 880000000000001
MOCK_USER_CODE = "HATSUNE1"
WORD_ID_BASE = 950000000000000
PALACE_ID_BASE = 951000000000000
SLOT_ID_BASE = 952000000000000
AR_SCAN_ID_BASE = 953000000000000
PREFERENCE_ID = 954000000000001


WORDS: list[dict[str, str]] = [
    {
        "key": "monitor",
        "en": "monitor",
        "en_phonetic": "/ˈmɑːnɪtər/",
        "ja": "モニター",
        "ja_phonetic": "monitā",
        "zh": "显示器",
        "zh_phonetic": "xiǎn shì qì",
        "en_explanation": "A screen used to show information from a computer or camera feed.",
        "ja_explanation": "コンピューターや映像の情報を表示する画面。",
        "zh_explanation": "用于显示电脑或影像信息的屏幕设备。",
        "en_example": "The monitor displayed the design draft clearly.",
        "ja_example": "モニターにデザイン案がはっきり表示された。",
        "zh_example": "显示器清楚地展示了设计草图。",
    },
    {
        "key": "mug",
        "en": "mug",
        "en_phonetic": "/mʌɡ/",
        "ja": "マグカップ",
        "ja_phonetic": "magukappu",
        "zh": "马克杯",
        "zh_phonetic": "mǎ kè bēi",
        "en_explanation": "A cup with a handle, usually used for hot drinks.",
        "ja_explanation": "取っ手のある、温かい飲み物によく使うカップ。",
        "zh_explanation": "带把手、常用于热饮的杯子。",
        "en_example": "She poured fresh coffee into the white mug.",
        "ja_example": "彼女は白いマグカップにコーヒーを注いだ。",
        "zh_example": "她把新煮的咖啡倒进白色马克杯。",
    },
    {
        "key": "keyboard",
        "en": "keyboard",
        "en_phonetic": "/ˈkiːbɔːrd/",
        "ja": "キーボード",
        "ja_phonetic": "kībōdo",
        "zh": "键盘",
        "zh_phonetic": "jiàn pán",
        "en_explanation": "A set of keys used to type commands or text into a computer.",
        "ja_explanation": "コンピューターに文字や命令を入力するためのキーの集まり。",
        "zh_explanation": "用于向电脑输入文字或命令的一组按键。",
        "en_example": "The mechanical keyboard clicked softly on the desk.",
        "ja_example": "機械式キーボードが机の上で軽く鳴った。",
        "zh_example": "机械键盘在桌面上发出轻柔的敲击声。",
    },
    {
        "key": "laptop",
        "en": "laptop",
        "en_phonetic": "/ˈlæptɑːp/",
        "ja": "ノートパソコン",
        "ja_phonetic": "nōto pasokon",
        "zh": "笔记本电脑",
        "zh_phonetic": "bǐ jì běn diàn nǎo",
        "en_explanation": "A portable computer with a screen and keyboard in one body.",
        "ja_explanation": "画面とキーボードが一体になった持ち運べるコンピューター。",
        "zh_explanation": "屏幕和键盘一体、便于携带的电脑。",
        "en_example": "The laptop stayed open beside the coffee.",
        "ja_example": "ノートパソコンはコーヒーの横で開いたままだった。",
        "zh_example": "笔记本电脑摊开放在咖啡旁边。",
    },
    {
        "key": "notebook",
        "en": "notebook",
        "en_phonetic": "/ˈnoʊtbʊk/",
        "ja": "ノート",
        "ja_phonetic": "nōto",
        "zh": "笔记本",
        "zh_phonetic": "bǐ jì běn",
        "en_explanation": "A book of blank or ruled pages for notes and sketches.",
        "ja_explanation": "メモやスケッチを書くための紙の冊子。",
        "zh_explanation": "用于记录文字或草图的本子。",
        "en_example": "A small notebook held the new vocabulary list.",
        "ja_example": "小さなノートに新しい単語リストが書かれていた。",
        "zh_example": "小笔记本里写着新的单词清单。",
    },
    {
        "key": "camera",
        "en": "camera",
        "en_phonetic": "/ˈkæmərə/",
        "ja": "カメラ",
        "ja_phonetic": "kamera",
        "zh": "相机",
        "zh_phonetic": "xiàng jī",
        "en_explanation": "A device used to capture photographs or video.",
        "ja_explanation": "写真や動画を撮影するための機器。",
        "zh_explanation": "用于拍摄照片或视频的设备。",
        "en_example": "The camera lens caught the morning light.",
        "ja_example": "カメラのレンズが朝の光を捉えた。",
        "zh_example": "相机镜头捕捉到了清晨的光线。",
    },
    {
        "key": "headphones",
        "en": "headphones",
        "en_phonetic": "/ˈhedfoʊnz/",
        "ja": "ヘッドホン",
        "ja_phonetic": "heddohon",
        "zh": "耳机",
        "zh_phonetic": "ěr jī",
        "en_explanation": "A pair of speakers worn over or in the ears.",
        "ja_explanation": "耳に装着して音を聞くための機器。",
        "zh_explanation": "戴在耳朵上或塞入耳中听声音的设备。",
        "en_example": "His headphones rested beside the notebook.",
        "ja_example": "ヘッドホンはノートの横に置かれていた。",
        "zh_example": "他的耳机放在笔记本旁边。",
    },
    {
        "key": "charger",
        "en": "charger",
        "en_phonetic": "/ˈtʃɑːrdʒər/",
        "ja": "充電器",
        "ja_phonetic": "jūdenki",
        "zh": "充电器",
        "zh_phonetic": "chōng diàn qì",
        "en_explanation": "A device that supplies power to a battery.",
        "ja_explanation": "バッテリーに電力を送るための機器。",
        "zh_explanation": "给电池或设备补充电力的装置。",
        "en_example": "The charger cable curved under the desk lamp.",
        "ja_example": "充電器のケーブルがデスクライトの下で曲がっていた。",
        "zh_example": "充电器线缆弯在台灯下面。",
    },
    {
        "key": "bottle",
        "en": "bottle",
        "en_phonetic": "/ˈbɑːtl/",
        "ja": "ボトル",
        "ja_phonetic": "botoru",
        "zh": "水瓶",
        "zh_phonetic": "shuǐ píng",
        "en_explanation": "A container with a narrow neck for holding liquids.",
        "ja_explanation": "液体を入れる細い口の容器。",
        "zh_explanation": "用于盛放液体、瓶口较窄的容器。",
        "en_example": "The bottle reflected the cafe window.",
        "ja_example": "ボトルにカフェの窓が映っていた。",
        "zh_example": "水瓶映出了咖啡馆的窗户。",
    },
    {
        "key": "umbrella",
        "en": "umbrella",
        "en_phonetic": "/ʌmˈbrelə/",
        "ja": "傘",
        "ja_phonetic": "kasa",
        "zh": "雨伞",
        "zh_phonetic": "yǔ sǎn",
        "en_explanation": "A folding cover held above the head to block rain or sun.",
        "ja_explanation": "雨や日差しを避けるために頭上で持つ道具。",
        "zh_explanation": "举在头顶遮雨或遮阳的可折叠工具。",
        "en_example": "The wet umbrella leaned against the entrance wall.",
        "ja_example": "濡れた傘が入口の壁に立てかけられていた。",
        "zh_example": "湿雨伞靠在入口墙边。",
    },
    {
        "key": "ticket",
        "en": "ticket",
        "en_phonetic": "/ˈtɪkɪt/",
        "ja": "切符",
        "ja_phonetic": "kippu",
        "zh": "车票",
        "zh_phonetic": "chē piào",
        "en_explanation": "A printed or digital pass that allows travel or entry.",
        "ja_explanation": "移動や入場を許可する紙またはデジタルの券。",
        "zh_explanation": "用于乘车或入场的纸质或电子凭证。",
        "en_example": "The ticket slipped halfway out of the wallet.",
        "ja_example": "切符が財布から半分出ていた。",
        "zh_example": "车票从钱包里露出了一半。",
    },
    {
        "key": "train",
        "en": "train",
        "en_phonetic": "/treɪn/",
        "ja": "電車",
        "ja_phonetic": "densha",
        "zh": "电车",
        "zh_phonetic": "diàn chē",
        "en_explanation": "A connected set of carriages that runs on rails.",
        "ja_explanation": "線路の上を走る連結された車両。",
        "zh_explanation": "沿轨道行驶的一组连接车辆。",
        "en_example": "The train arrived beside the crowded platform.",
        "ja_example": "電車が混雑したホームに到着した。",
        "zh_example": "电车驶入拥挤的站台旁。",
    },
    {
        "key": "station",
        "en": "station",
        "en_phonetic": "/ˈsteɪʃn/",
        "ja": "駅",
        "ja_phonetic": "eki",
        "zh": "车站",
        "zh_phonetic": "chē zhàn",
        "en_explanation": "A place where trains, buses, or other transport services stop.",
        "ja_explanation": "電車やバスなどが発着する場所。",
        "zh_explanation": "火车、公交等交通工具停靠的地点。",
        "en_example": "The station sign glowed above the stairs.",
        "ja_example": "駅の看板が階段の上で光っていた。",
        "zh_example": "车站标识在楼梯上方发光。",
    },
    {
        "key": "coffee",
        "en": "coffee",
        "en_phonetic": "/ˈkɔːfi/",
        "ja": "コーヒー",
        "ja_phonetic": "kōhī",
        "zh": "咖啡",
        "zh_phonetic": "kā fēi",
        "en_explanation": "A hot or iced drink made from roasted coffee beans.",
        "ja_explanation": "焙煎したコーヒー豆から作る飲み物。",
        "zh_explanation": "由烘焙咖啡豆制成的热饮或冷饮。",
        "en_example": "The coffee left a warm ring on the table.",
        "ja_example": "コーヒーがテーブルに温かい輪を残した。",
        "zh_example": "咖啡在桌上留下了温热的圆痕。",
    },
    {
        "key": "pastry",
        "en": "pastry",
        "en_phonetic": "/ˈpeɪstri/",
        "ja": "ペストリー",
        "ja_phonetic": "pesutorī",
        "zh": "酥皮点心",
        "zh_phonetic": "sū pí diǎn xīn",
        "en_explanation": "A baked food made with light layered dough.",
        "ja_explanation": "薄い層の生地を焼いて作る菓子。",
        "zh_explanation": "用层状面团烘烤制成的点心。",
        "en_example": "A flaky pastry sat beside the menu.",
        "ja_example": "サクサクのペストリーがメニューの横にあった。",
        "zh_example": "酥皮点心放在菜单旁边。",
    },
    {
        "key": "menu",
        "en": "menu",
        "en_phonetic": "/ˈmenjuː/",
        "ja": "メニュー",
        "ja_phonetic": "menyū",
        "zh": "菜单",
        "zh_phonetic": "cài dān",
        "en_explanation": "A list of food, drinks, or options available to choose.",
        "ja_explanation": "選べる料理、飲み物、項目の一覧。",
        "zh_explanation": "可选择的食物、饮品或项目清单。",
        "en_example": "The menu was clipped to a small metal stand.",
        "ja_example": "メニューは小さな金属スタンドに挟まれていた。",
        "zh_example": "菜单夹在小金属架上。",
    },
    {
        "key": "chair",
        "en": "chair",
        "en_phonetic": "/tʃer/",
        "ja": "椅子",
        "ja_phonetic": "isu",
        "zh": "椅子",
        "zh_phonetic": "yǐ zi",
        "en_explanation": "A seat with a back for one person.",
        "ja_explanation": "一人が座るための背もたれ付きの家具。",
        "zh_explanation": "供一个人坐、有靠背的家具。",
        "en_example": "The wooden chair waited beside the desk.",
        "ja_example": "木の椅子が机の横に置かれていた。",
        "zh_example": "木椅放在书桌旁边。",
    },
    {
        "key": "desk",
        "en": "desk",
        "en_phonetic": "/desk/",
        "ja": "机",
        "ja_phonetic": "tsukue",
        "zh": "书桌",
        "zh_phonetic": "shū zhuō",
        "en_explanation": "A table used for reading, writing, or computer work.",
        "ja_explanation": "読書、書き物、パソコン作業に使うテーブル。",
        "zh_explanation": "用于阅读、写作或电脑工作的桌子。",
        "en_example": "The desk was covered with cables and notes.",
        "ja_example": "机の上にはケーブルとメモが広がっていた。",
        "zh_example": "书桌上铺着线缆和便签。",
    },
    {
        "key": "lamp",
        "en": "lamp",
        "en_phonetic": "/læmp/",
        "ja": "ランプ",
        "ja_phonetic": "ranpu",
        "zh": "台灯",
        "zh_phonetic": "tái dēng",
        "en_explanation": "A light source, often placed on a table or desk.",
        "ja_explanation": "机やテーブルに置くことが多い照明器具。",
        "zh_explanation": "常放在桌面上的照明工具。",
        "en_example": "The lamp made the notebook page glow.",
        "ja_example": "ランプがノートのページを明るく照らした。",
        "zh_example": "台灯让笔记本页面泛起暖光。",
    },
    {
        "key": "book",
        "en": "book",
        "en_phonetic": "/bʊk/",
        "ja": "本",
        "ja_phonetic": "hon",
        "zh": "书",
        "zh_phonetic": "shū",
        "en_explanation": "A written or printed work made of pages.",
        "ja_explanation": "ページで構成された印刷または電子の読み物。",
        "zh_explanation": "由页面组成的书写或印刷作品。",
        "en_example": "The book opened to a page about travel.",
        "ja_example": "本は旅行についてのページで開いていた。",
        "zh_example": "书翻开在关于旅行的那一页。",
    },
    {
        "key": "pen",
        "en": "pen",
        "en_phonetic": "/pen/",
        "ja": "ペン",
        "ja_phonetic": "pen",
        "zh": "笔",
        "zh_phonetic": "bǐ",
        "en_explanation": "A small tool used for writing with ink.",
        "ja_explanation": "インクで文字を書くための小さな道具。",
        "zh_explanation": "用墨水书写的小工具。",
        "en_example": "A black pen rolled toward the edge.",
        "ja_example": "黒いペンが端へ転がった。",
        "zh_example": "黑色的笔滚向桌沿。",
    },
    {
        "key": "wallet",
        "en": "wallet",
        "en_phonetic": "/ˈwɑːlɪt/",
        "ja": "財布",
        "ja_phonetic": "saifu",
        "zh": "钱包",
        "zh_phonetic": "qián bāo",
        "en_explanation": "A small case used to carry money, cards, and tickets.",
        "ja_explanation": "お金、カード、切符を入れる小さなケース。",
        "zh_explanation": "用于装钱、卡片和票据的小包。",
        "en_example": "The wallet lay open beside the ticket.",
        "ja_example": "財布は切符の横で開いていた。",
        "zh_example": "钱包敞开放在车票旁。",
    },
    {
        "key": "watch",
        "en": "watch",
        "en_phonetic": "/wɑːtʃ/",
        "ja": "腕時計",
        "ja_phonetic": "udedokei",
        "zh": "手表",
        "zh_phonetic": "shǒu biǎo",
        "en_explanation": "A small clock worn on the wrist.",
        "ja_explanation": "手首につける小さな時計。",
        "zh_explanation": "戴在手腕上的小型时钟。",
        "en_example": "The watch showed five minutes before departure.",
        "ja_example": "腕時計は出発五分前を示していた。",
        "zh_example": "手表显示离出发还有五分钟。",
    },
    {
        "key": "glasses",
        "en": "glasses",
        "en_phonetic": "/ˈɡlæsɪz/",
        "ja": "眼鏡",
        "ja_phonetic": "megane",
        "zh": "眼镜",
        "zh_phonetic": "yǎn jìng",
        "en_explanation": "Lenses in a frame worn to improve vision or protect the eyes.",
        "ja_explanation": "視力補正や目の保護のためにかけるレンズ付きの道具。",
        "zh_explanation": "用于矫正视力或保护眼睛的镜片框架。",
        "en_example": "The glasses reflected the station lights.",
        "ja_example": "眼鏡に駅の明かりが映っていた。",
        "zh_example": "眼镜映出了车站的灯光。",
    },
    {
        "key": "phone",
        "en": "phone",
        "en_phonetic": "/foʊn/",
        "ja": "スマートフォン",
        "ja_phonetic": "sumātofon",
        "zh": "手机",
        "zh_phonetic": "shǒu jī",
        "en_explanation": "A handheld device used for calls, messages, apps, and photos.",
        "ja_explanation": "通話、メッセージ、アプリ、撮影に使う携帯端末。",
        "zh_explanation": "用于通话、消息、应用和拍照的手持设备。",
        "en_example": "The phone buzzed under the folded napkin.",
        "ja_example": "スマートフォンが折ったナプキンの下で震えた。",
        "zh_example": "手机在折叠餐巾下震动了一下。",
    },
    {
        "key": "bag",
        "en": "bag",
        "en_phonetic": "/bæɡ/",
        "ja": "バッグ",
        "ja_phonetic": "baggu",
        "zh": "包",
        "zh_phonetic": "bāo",
        "en_explanation": "A flexible container used for carrying personal items.",
        "ja_explanation": "持ち物を運ぶための柔らかい入れ物。",
        "zh_explanation": "用于携带个人物品的柔性容器。",
        "en_example": "The bag hung from the back of the chair.",
        "ja_example": "バッグは椅子の背に掛かっていた。",
        "zh_example": "包挂在椅背上。",
    },
    {
        "key": "spoon",
        "en": "spoon",
        "en_phonetic": "/spuːn/",
        "ja": "スプーン",
        "ja_phonetic": "supūn",
        "zh": "勺子",
        "zh_phonetic": "sháo zi",
        "en_explanation": "A utensil with a small bowl-shaped end for eating or stirring.",
        "ja_explanation": "食べ物をすくったり混ぜたりするための小さなくぼみのある道具。",
        "zh_explanation": "用于舀取食物或搅拌的小凹形餐具。",
        "en_example": "The spoon tapped gently against the cup.",
        "ja_example": "スプーンがカップに軽く当たった。",
        "zh_example": "勺子轻轻碰到了杯壁。",
    },
    {
        "key": "plate",
        "en": "plate",
        "en_phonetic": "/pleɪt/",
        "ja": "皿",
        "ja_phonetic": "sara",
        "zh": "盘子",
        "zh_phonetic": "pán zi",
        "en_explanation": "A flat dish used for serving food.",
        "ja_explanation": "食べ物を盛るための平たい器。",
        "zh_explanation": "用于盛放食物的浅平餐具。",
        "en_example": "The plate held the last piece of pastry.",
        "ja_example": "皿には最後のペストリーが残っていた。",
        "zh_example": "盘子里剩着最后一块酥皮点心。",
    },
    {
        "key": "window",
        "en": "window",
        "en_phonetic": "/ˈwɪndoʊ/",
        "ja": "窓",
        "ja_phonetic": "mado",
        "zh": "窗户",
        "zh_phonetic": "chuāng hu",
        "en_explanation": "An opening in a wall or vehicle fitted with glass.",
        "ja_explanation": "壁や乗り物にあるガラス付きの開口部。",
        "zh_explanation": "墙体或交通工具上装有玻璃的开口。",
        "en_example": "Rain traced thin lines down the window.",
        "ja_example": "雨が窓に細い線を描いた。",
        "zh_example": "雨水在窗户上划出细线。",
    },
    {
        "key": "router",
        "en": "router",
        "en_phonetic": "/ˈruːtər/",
        "ja": "ルーター",
        "ja_phonetic": "rūtā",
        "zh": "路由器",
        "zh_phonetic": "lù yóu qì",
        "en_explanation": "A device that directs internet traffic between networks.",
        "ja_explanation": "ネットワーク間の通信を振り分ける機器。",
        "zh_explanation": "在网络之间转发互联网数据的设备。",
        "en_example": "The router blinked quietly near the shelf.",
        "ja_example": "ルーターは棚の近くで静かに点滅していた。",
        "zh_example": "路由器在架子旁安静地闪烁。",
    },
    {
        "key": "suitcase",
        "en": "suitcase",
        "en_phonetic": "/ˈsuːtkeɪs/",
        "ja": "スーツケース",
        "ja_phonetic": "sūtsukēsu",
        "zh": "行李箱",
        "zh_phonetic": "xíng lǐ xiāng",
        "en_explanation": "A rectangular case used to carry clothes and travel items.",
        "ja_explanation": "衣類や旅行用品を入れて運ぶ箱型のかばん。",
        "zh_explanation": "用于携带衣物和旅行用品的箱包。",
        "en_example": "The suitcase waited by the station bench.",
        "ja_example": "スーツケースは駅のベンチの横で待っていた。",
        "zh_example": "行李箱停在车站长椅旁。",
    },
    {
        "key": "escalator",
        "en": "escalator",
        "en_phonetic": "/ˈeskəleɪtər/",
        "ja": "エスカレーター",
        "ja_phonetic": "esukarētā",
        "zh": "自动扶梯",
        "zh_phonetic": "zì dòng fú tī",
        "en_explanation": "A moving staircase that carries people between floors.",
        "ja_explanation": "人を階の間で運ぶ動く階段。",
        "zh_explanation": "在人们上下楼层时移动的阶梯设备。",
        "en_example": "The escalator carried commuters toward the platform.",
        "ja_example": "エスカレーターが通勤客をホームへ運んだ。",
        "zh_example": "自动扶梯把通勤者送向站台。",
    },
]


SCENES: list[dict[str, Any]] = [
    {
        "key": "asakusa_quiet_cafe",
        "name": "浅草静谧咖啡馆",
        "slots": [
            ("window_table", "窗边木桌", "晨光落在窗边木桌的边缘"),
            ("ceramic_cup", "陶瓷杯旁", "白色陶瓷杯旁留着咖啡香气"),
            ("counter_keyboard", "吧台键盘", "吧台后方的键盘靠近收银屏"),
            ("open_laptop", "打开的笔记本电脑", "笔记本电脑摊开放在木桌中央"),
            ("paper_notebook", "纸质笔记本", "纸质笔记本夹着一张便签"),
            ("lens_corner", "相机镜头角落", "相机镜头静静放在桌角"),
        ],
    },
    {
        "key": "shibuya_work_desk",
        "name": "涩谷深空工作桌",
        "slots": [
            ("audio_pad", "耳机软垫", "耳机软垫压着一角便签"),
            ("cable_loop", "充电线弯折处", "充电线在灯下绕出一个小圈"),
            ("water_bottle", "透明水瓶", "水瓶折射出桌面的冷光"),
            ("rain_umbrella", "雨伞挂钩", "雨伞挂在桌旁的小钩子上"),
            ("wallet_ticket", "钱包车票夹层", "车票从钱包夹层里露出"),
            ("rail_model", "桌面电车模型", "小电车模型停在显示器下方"),
        ],
    },
    {
        "key": "tokyo_station_route",
        "name": "东京站换乘线",
        "slots": [
            ("station_sign", "车站标识", "车站标识悬在楼梯上方"),
            ("coffee_stand", "站内咖啡摊", "咖啡杯放在换乘通道旁"),
            ("pastry_case", "玻璃点心柜", "酥皮点心在玻璃柜里发亮"),
            ("menu_clip", "菜单夹", "菜单被夹在金属小架上"),
            ("waiting_chair", "候车椅", "候车椅旁放着一只包"),
            ("ticket_desk", "问询书桌", "问询书桌上堆着地图"),
        ],
    },
    {
        "key": "rainy_apartment_entry",
        "name": "雨天公寓玄关",
        "slots": [
            ("entry_lamp", "玄关台灯", "台灯照亮湿漉漉的地面"),
            ("open_book", "翻开的书", "一本书翻开放在矮柜上"),
            ("black_pen", "黑色签字笔", "黑色签字笔压住一张收据"),
            ("travel_wallet", "旅行钱包", "旅行钱包靠着钥匙盘"),
            ("silver_watch", "银色手表", "银色手表摆在门口托盘里"),
            ("round_glasses", "圆框眼镜", "圆框眼镜映着门口灯光"),
        ],
    },
    {
        "key": "night_study_corner",
        "name": "夜间学习角",
        "slots": [
            ("phone_shadow", "手机暗影", "手机半藏在折叠餐巾下"),
            ("chair_bag", "椅背背包", "背包挂在椅背上形成清晰轮廓"),
            ("stirring_spoon", "搅拌勺", "勺子斜靠在杯沿"),
            ("small_plate", "小盘子", "盘子里留着最后一口点心"),
            ("rain_window", "雨痕窗户", "窗户上有细细的雨痕"),
            ("blinking_router", "闪烁路由器", "路由器在书架旁安静闪烁"),
        ],
    },
]


def connect():
    return pg.connect(
        host=os.environ.get("LINGOLENS_DB_HOST", "hitsuzi.japaneast.cloudapp.azure.com"),
        port=int(os.environ.get("LINGOLENS_DB_PORT", "5432")),
        database=os.environ.get("LINGOLENS_DB_NAME", "lingolens"),
        user=os.environ.get("LINGOLENS_DB_USER", "postgres"),
        password=os.environ.get("LINGOLENS_DB_PASSWORD", "yww.321"),
    )


def split_sql(sql_text: str) -> list[str]:
    statements: list[str] = []
    current: list[str] = []
    in_single_quote = False
    previous = ""
    for char in sql_text:
        if char == "'" and previous != "\\":
            in_single_quote = not in_single_quote
        if char == ";" and not in_single_quote:
            statement = "".join(current).strip()
            if statement:
                statements.append(statement)
            current = []
        else:
            current.append(char)
        previous = char
    tail = "".join(current).strip()
    if tail:
        statements.append(tail)
    return statements


def apply_schema(cur) -> None:
    schema_files = [
        ROOT / "src" / "main" / "resources" / "db" / "schema" / "user_auth.sql",
        ROOT / "sql" / "word_asset.sql",
        ROOT / "sql" / "memory_palace.sql",
        ROOT / "sql" / "review.sql",
    ]
    for schema_file in schema_files:
        sql_text = schema_file.read_text(encoding="utf-8")
        for statement in split_sql(sql_text):
            cur.execute(statement)
        print(f"applied schema: {schema_file.relative_to(ROOT)}")


def audio_path(word: str, lang: str) -> str:
    encoded = quote(word, safe="")
    if lang == "ja":
        return f"?le=jap&audio={encoded}&type=3"
    if lang == "zh":
        return f"?le=zh&audio={encoded}&type=2"
    return f"?audio={encoded}&type=2"


def language_payloads(word: dict[str, str]) -> list[dict[str, str]]:
    return [
        {
            "lang": "en",
            "word": word["en"],
            "phonetic": word["en_phonetic"],
            "pos": "noun",
            "explanation": word["en_explanation"],
            "example": word["en_example"],
            "pronunciationPath": audio_path(word["en"], "en"),
        },
        {
            "lang": "ja",
            "word": word["ja"],
            "phonetic": word["ja_phonetic"],
            "pos": "名詞",
            "explanation": word["ja_explanation"],
            "example": word["ja_example"],
            "pronunciationPath": audio_path(word["ja"], "ja"),
        },
        {
            "lang": "zh",
            "word": word["zh"],
            "phonetic": word["zh_phonetic"],
            "pos": "名词",
            "explanation": word["zh_explanation"],
            "example": word["zh_example"],
            "pronunciationPath": audio_path(word["zh"], "zh"),
        },
    ]


def image_prompt_for_asset(word: dict[str, str]) -> str:
    return (
        f"Generate a minimal LingoLens object study image for '{word['en']}' / "
        f"'{word['ja']}' / '{word['zh']}', crisp subject silhouette, softly blurred surrounding background, "
        "subtle glassmorphism lighting, optimized for mobile vocabulary cards."
    )


def image_prompt_for_slot(scene_name: str, slot_name: str, anchor: str, word: dict[str, str]) -> str:
    # This simulates the AI-image generation request. The generated image is then
    # treated as compressed and uploaded to the SSO image bed before insertion.
    return (
        f"AI image prompt: in the memory palace scene '{scene_name}', place '{word['en']}' "
        f"({word['ja']} / {word['zh']}) at anchor '{slot_name}'. {anchor}. "
        "Keep the main object sharply outlined while the surrounding environment has a gentle Gaussian blur."
    )


def ensure_hatsune_user(cur) -> int:
    cur.execute("SELECT id FROM users WHERE nickname = %s", (USER_NICKNAME,))
    row = cur.fetchone()
    if row:
        user_pk_id = row[0]
        cur.execute(
            """
            UPDATE users
            SET avatar_url = %s,
                email = %s,
                bio = %s,
                update_time = now()
            WHERE id = %s
            """,
            (
                "https://img.sso.internal/hatsune/avatar.webp",
                "hatsune@lingolens.mock",
                "LingoLens multilingual memory palace mock user.",
                user_pk_id,
            ),
        )
        return user_pk_id

    cur.execute(
        """
        INSERT INTO users (
            id, user_id, nickname, avatar_url, email, bio, password_hash, create_time, update_time
        ) VALUES (%s, %s, %s, %s, %s, %s, %s, now(), now())
        RETURNING id
        """,
        (
            MOCK_USER_ID,
            MOCK_USER_CODE,
            USER_NICKNAME,
            "https://img.sso.internal/hatsune/avatar.webp",
            "hatsune@lingolens.mock",
            "LingoLens multilingual memory palace mock user.",
            "$2a$10$mockedbcryptpasswordforhatsune000000000000000000000000",
        ),
    )
    return cur.fetchone()[0]


def clear_hatsune_learning_data(cur, user_pk_id: int) -> None:
    cur.execute("DELETE FROM review_records WHERE user_pk_id = %s", (user_pk_id,))
    cur.execute("DELETE FROM ar_scan_words WHERE user_pk_id = %s", (user_pk_id,))
    cur.execute("DELETE FROM memory_palace_words WHERE user_pk_id = %s", (user_pk_id,))
    cur.execute("DELETE FROM memory_palaces WHERE user_pk_id = %s", (user_pk_id,))
    cur.execute("DELETE FROM user_preferences WHERE user_pk_id = %s", (user_pk_id,))


def upsert_preferences(cur, user_pk_id: int) -> None:
    cur.execute(
        """
        INSERT INTO user_preferences (
            id, user_pk_id, source_language, target_language, ui_language, theme_mode, create_time, update_time
        ) VALUES (%s, %s, 'zh-CN', 'ja', 'zh-CN', 'dark', now(), now())
        ON CONFLICT (user_pk_id) DO UPDATE SET
            source_language = EXCLUDED.source_language,
            target_language = EXCLUDED.target_language,
            ui_language = EXCLUDED.ui_language,
            theme_mode = EXCLUDED.theme_mode,
            update_time = now()
        """,
        (PREFERENCE_ID, user_pk_id),
    )


def upsert_word_assets(cur) -> dict[str, int]:
    asset_ids: dict[str, int] = {}
    for index, word in enumerate(WORDS, start=1):
        payloads = json.dumps(language_payloads(word), ensure_ascii=False, separators=(",", ":"))
        cur.execute(
            """
            INSERT INTO word_assets (
                id,
                word_key,
                canonical_language,
                canonical_word,
                language_payloads,
                pronunciation_base_url,
                asset_image_url,
                asset_source,
                create_time,
                update_time
            ) VALUES (%s, %s, 'en', %s, %s, %s, %s, 'hatsune_mock', now(), now())
            ON CONFLICT (word_key) DO UPDATE SET
                canonical_language = EXCLUDED.canonical_language,
                canonical_word = EXCLUDED.canonical_word,
                language_payloads = EXCLUDED.language_payloads,
                pronunciation_base_url = EXCLUDED.pronunciation_base_url,
                asset_image_url = EXCLUDED.asset_image_url,
                asset_source = EXCLUDED.asset_source,
                update_time = now()
            RETURNING id
            """,
            (
                WORD_ID_BASE + index,
                word["key"],
                word["en"],
                payloads,
                BASE_AUDIO_URL,
                f"asset://word_scenes/{word['key']}.png",
            ),
        )
        asset_ids[word["key"]] = cur.fetchone()[0]
    return asset_ids


def insert_palaces_and_slots(cur, user_pk_id: int, asset_ids: dict[str, int]) -> None:
    word_index = 0
    for palace_index, scene in enumerate(SCENES, start=1):
        palace_id = PALACE_ID_BASE + palace_index
        cover_url = f"asset://word_scenes/{WORDS[word_index]['key']}.png"
        cur.execute(
            """
            INSERT INTO memory_palaces (
                id, user_pk_id, scene_key, scene_name, cover_url, word_count, create_time, update_time
            ) VALUES (%s, %s, %s, %s, %s, 0, now(), now())
            """,
            (palace_id, user_pk_id, scene["key"], scene["name"], cover_url),
        )

        for slot_index, (slot_key, slot_name, anchor_description) in enumerate(scene["slots"], start=1):
            word = WORDS[word_index]
            word_index += 1
            slot_global_index = (palace_index - 1) * 10 + slot_index
            slot_image_url = f"asset://word_scenes/{word['key']}.png"
            cur.execute(
                """
                INSERT INTO memory_palace_words (
                    id,
                    palace_id,
                    user_pk_id,
                    word_asset_id,
                    slot_key,
                    slot_name,
                    anchor_description,
                    image_optimized,
                    image_upload_provider,
                    source_image_url,
                    create_time,
                    update_time
                ) VALUES (%s, %s, %s, %s, %s, %s, %s, TRUE, 'ai-generated', %s, now(), now())
                """,
                (
                    SLOT_ID_BASE + slot_global_index,
                    palace_id,
                    user_pk_id,
                    asset_ids[word["key"]],
                    f"palace{palace_index}_{slot_key}",
                    slot_name,
                    anchor_description,
                    slot_image_url,
                ),
            )
            cur.execute(
                """
                INSERT INTO ar_scan_words (
                    id,
                    user_pk_id,
                    word_asset_id,
                    source_image_url,
                    scene_name,
                    first_palace_id,
                    create_time,
                    update_time
                ) VALUES (%s, %s, %s, %s, %s, %s, now(), now())
                ON CONFLICT (user_pk_id, word_asset_id) DO UPDATE SET
                    source_image_url = EXCLUDED.source_image_url,
                    scene_name = EXCLUDED.scene_name,
                    first_palace_id = EXCLUDED.first_palace_id,
                    update_time = now()
                """,
                (
                    AR_SCAN_ID_BASE + slot_global_index,
                    user_pk_id,
                    asset_ids[word["key"]],
                    slot_image_url,
                    scene["name"],
                    palace_id,
                ),
            )

        cur.execute(
            """
            UPDATE memory_palaces palace
            SET word_count = (
                    SELECT COUNT(1)
                    FROM memory_palace_words word
                    WHERE word.palace_id = palace.id
                ),
                update_time = now()
            WHERE palace.id = %s
            """,
            (palace_id,),
        )


def seed_database(apply_schema_first: bool) -> None:
    conn = connect()
    try:
        cur = conn.cursor()
        if apply_schema_first:
            apply_schema(cur)
        user_pk_id = ensure_hatsune_user(cur)
        clear_hatsune_learning_data(cur, user_pk_id)
        upsert_preferences(cur, user_pk_id)
        asset_ids = upsert_word_assets(cur)
        insert_palaces_and_slots(cur, user_pk_id, asset_ids)
        conn.commit()
        print(f"seeded user={USER_NICKNAME} user_pk_id={user_pk_id}")
        print(f"seeded word_assets={len(WORDS)} palaces={len(SCENES)} slots={sum(len(scene['slots']) for scene in SCENES)}")
    except Exception:
        conn.rollback()
        raise
    finally:
        conn.close()


def main() -> None:
    parser = argparse.ArgumentParser(description="Seed LingoLens hatsune mock data using the JSON word asset schema.")
    parser.add_argument("--apply-schema", action="store_true", help="Apply local schema migration SQL before seeding.")
    args = parser.parse_args()
    seed_database(apply_schema_first=args.apply_schema)


if __name__ == "__main__":
    main()
