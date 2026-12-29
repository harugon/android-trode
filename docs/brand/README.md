<p align="center">
  <img src="hero.svg" width="100%" alt="Trode。Your day, in tracks. 蛍光ピンクの地を、足あとが右上へ歩いていく">
</p>

# Trode ブランドガイド

**動いたら跡、止まったら点。**

通った道には踏み跡を、いた場所には点を残す。Trode の名前・ロゴ・色・画面は、どれもこの一言からできています。
画面を作るときの細かい基準は [UI の作り方の基準](../ui-guidelines.md) にあります。

[名前](#名前) ・ [踏み跡](#踏み跡) ・ [アイコン](#アイコン) ・ [ロゴの文字](#ロゴの文字) ・ [色](#色) ・ [使い方の決まり](#使い方の決まり) ・ [画面](#画面) ・ [言葉](#言葉) ・ [ファイル](#ファイル)

## 名前

**Trode（トロード）** は、英語の tread（踏む）の昔の過去形です。
tread には名詞の意味もあり、靴底・タイヤ・車輪の「地面やレールに触れる面」と、そこに残る「跡」の両方を指します。
歩きも電車も「踏む」の一語で言えるので、移動を色だけでなく、残す跡の形でも描き分けます。

> 山では、人が歩いてできたかすかな道を「踏み跡」と呼びます。枝に結んだピンクのテープが、その先を教えてくれることもあります。
>
> Trode は、それを毎日の道にします。
>
> 通った道に踏み跡を、いた場所に点を。あとで開けば、その日をもう一度たどれます。

## 踏み跡

移動手段ごとに、跡の形と色が決まっています。地図・タイムライン・1日の距離の帯・ウィジェットで、同じ形を使います。

| 手段 | 跡 | 形 |
|---|---|---|
| **歩行** | <picture><source media="(prefers-color-scheme: dark)" srcset="tracks/walk-dark.svg"><img src="tracks/walk-light.svg" width="260" alt="歩行の跡"></picture> | 靴底。左右の刻みが交互に続く |
| **ランニング** | <picture><source media="(prefers-color-scheme: dark)" srcset="tracks/run-dark.svg"><img src="tracks/run-light.svg" width="260" alt="ランニングの跡"></picture> | 同じ靴底で、歩幅が広い |
| **自転車** | <picture><source media="(prefers-color-scheme: dark)" srcset="tracks/bike-dark.svg"><img src="tracks/bike-light.svg" width="260" alt="自転車の跡"></picture> | 細いわだちが1本 |
| **車** | <picture><source media="(prefers-color-scheme: dark)" srcset="tracks/road-dark.svg"><img src="tracks/road-light.svg" width="260" alt="車の跡"></picture> | 太い線が1本。同じ道を往復しても、線がからまない |
| **電車** | <picture><source media="(prefers-color-scheme: dark)" srcset="tracks/rail-dark.svg"><img src="tracks/rail-light.svg" width="260" alt="電車の跡"></picture> | レールと枕木。色も車と分けて青にする |
| **決められない乗り物** | <picture><source media="(prefers-color-scheme: dark)" srcset="tracks/vehicle-dark.svg"><img src="tracks/vehicle-light.svg" width="260" alt="決められない乗り物の跡"></picture> | 車か電車か分からないときは、車より少し細い、淡い紫の線 |
| **記録なし** | <picture><source media="(prefers-color-scheme: dark)" srcset="tracks/gap-dark.svg"><img src="tracks/gap-light.svg" width="260" alt="記録なしの跡"></picture> | 点の並び |
| **滞在** | <picture><source media="(prefers-color-scheme: dark)" srcset="tracks/stay-dark.svg"><img src="tracks/stay-light.svg" width="260" alt="滞在の跡"></picture> | 丸い点。中の絵は自宅・職場・ほかの3つ |

地図に置くと、こう見えます（架空の街で描いた説明用の図です）。

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="map-dark.svg">
  <img src="map-light.svg" width="100%" alt="架空の街の1日。歩いて駅へ行き、電車、歩き、自転車、車と続く道を、手段ごとの跡で描いた図。いた場所は丸い点">
</picture>

## アイコン

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="icon-build-dark.svg">
  <img src="icon-build-light.svg" width="340" align="right" alt="左右の靴底を14度かたむけ、中央66dpの円に収めた図">
</picture>

名前は **二歩**。左右の靴底を、土踏まずで切った形です。

- ひと足の中に、長い部分と短い部分がある。長いほうが移動、短いほうが滞在で、アプリの中身と同じ組み合わせ
- 全体を **14度** かたむけ、右足を前に出す。止まった足形ではなく、歩いている途中に見せるため
- 指や靴ひもは描かない。4つのかたまりと濃いピンクだけで見分ける
- 絵柄は、どの形で切り抜かれても欠けない中央 **66dp** の円に収める

<br clear="right">

<img src="icon-shapes.svg" width="640" alt="左から、丸、スクワークル、角丸、明るいテーマアイコン、暗いテーマアイコン、通知の1色">

左の3つは端末ごとの切り抜き、続く2つは壁紙の色に合わせるテーマアイコン、右端は通知の1色です。1色にしても形は変えません。

## ロゴの文字

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="wordmark-dark.svg">
  <img src="wordmark-light.svg" width="360" alt="Trode">
</picture>

T だけを踏み跡のブロックで組み、残りは Google Sans Flex の太字です。文字の色は土色か白だけにし、ピンクにはしません。ピンクの地に置くときは土色を使います。

## 色

土の色を土台にして、ピンクは目印だけに使います。画面と滞在を濃い土色にそろえ、色を移動のために空けておきます。

<img src="palette.svg" width="100%" alt="配色。上の段は土 #241C20、テープ #FF5E94、紙 #FBF9F9。下の段は歩行 #DB2263、ランニング #C68000、自転車 #45919C、車 #5A41CF、電車 #0B6EC8、決められない乗り物 #8E82D8">

| 名前 | ライト | ダーク | 使うところ |
|---|---|---|---|
| 土 | `#241C20` | `#F6EDF0` | ボタン・見出し・滞在の点 |
| テープ | `#FF5E94` | `#FF6F9F` | アイコンの地・選んでいる項目 |
| 紙 | `#FBF9F9` | `#161113` | 画面の地 |
| 歩行 | `#DB2263` | `#FF6496` | 歩行の跡 |
| ランニング | `#C68000` | `#F7C04A` | ランニングの跡 |
| 自転車 | `#45919C` | `#3FC0CE` | 自転車の跡 |
| 車 | `#5A41CF` | `#8C66FB` | 車の跡。車と電車をまとめた合計（統計など）・飛行機や船 |
| 電車 | `#0B6EC8` | `#45A0F0` | 電車の跡・乗った鉄道 |
| 決められない乗り物 | `#8E82D8` | `#C4BAF2` | 車か電車か分からない乗り物の跡 |

### 読みやすさ

文字は背景との明るさの差を 4.5:1 以上、図形は 3:1 以上にします。

| 組み合わせ | ライト | ダーク |
|---|---|---|
| 本文と画面の地 | 16.7 | 15.0 |
| 補足の文字と画面の地 | 7.4 | 10.5 |
| ボタンの文字とボタン | 16.6 | 13.7 |
| 選んでいる項目の絵とテープ | 5.8 | 6.4 |
| 跡のうち、いちばん差が小さいものと画面の地 | 3.1（ランニング） | 4.8（車） |

テープのピンクは白い地の文字には明るすぎるので、文字の強調には `#B8154D`（ダークは `#FF8FB3`）を使います。

### 色の見え方が違っても

<img src="color-vision.svg" width="100%" alt="同じ5つの跡を4通りの見え方で並べた図。左上はふつうの見え方、右上は赤、左下は緑、右下は青を感じにくい見え方">

左上がふつうの見え方、右上が赤（1型）、左下が緑（2型）、右下が青（3型）を感じにくい見え方です。上から、歩行・ランニング・自転車・車・電車。
似た色になっても、跡の形で区別できます。
車と決められない乗り物は、どちらも1本の線で形が近いので、線の太さ・色の濃さに加えて、タイムラインではアイコンと名前でも伝えます。見え方は計算で再現したもので、実際の方に確かめてもらったものではありません。

## 使い方の決まり

| | |
|---|---|
| <img src="rule-shape.svg" width="400" alt="白黒にした、歩行、車、電車の跡"><br>**色が消えても、形で分かる**<br>白黒で印刷しても、移動手段が読み取れるようにします。 | <img src="rule-zoom.svg" width="400" alt="上は寄った地図の歩行の跡、下は引いた地図の1本の線"><br>**引いた地図では、ただの線に戻す**<br>跡の形は、街の広さまで寄ったときだけ出します。 |
| <img src="rule-tape.svg" width="400" alt="下のバーで、選んでいる項目だけがピンク"><br>**ピンクの塗りは、1画面に1つ**<br>いちばん見てほしいところだけに塗ります。警告には使いません。 | <img src="rule-cut.svg" width="400" alt="左は角の丸いボタン、右は14度の切り口のロゴの一部"><br>**部品は丸く、切り口はブランドだけに**<br>ボタンやカードは Material 3 の角丸にし、斜めの切り口はアイコン・ロゴ・踏み跡だけに使います。 |

ロゴとアイコンで避けること:

- 縦横の比を変える、影や縁取りを付ける、かたむきを変える
- アイコンの地と足形の色を、上の「アイコン」にない組み合わせにする
- 足形の左右を入れ替える

## 画面

<p align="center">
  <img src="../images/timeline-light.webp" width="260" alt="タイムライン（ライト）。架空の1日">
  <img src="../images/timeline-dark.webp" width="260" alt="タイムライン（ダーク）。架空の1日">
</p>

左の線が、地図と同じ踏み跡です。滞在はどれも土の色の丸にし、場所の種類は名前の横のラベルで伝えます。ダークでは滞在の丸が明るい色に変わります。

大きな数字は Google Sans Flex、日本語は端末の書体のままにします。

## 言葉

| 使うところ | 言葉 |
|---|---|
| ひとことで | きょうの踏み跡を、自動で。 |
| 英語 | Your day, in tracks. |
| 短い説明 | 通った道といた場所を自動で記録し、1日の地図とタイムラインにします。 |
| 読み方 | はじめて出すところでは「Trode（トロード）」と書く |

- 画面では「記録中」「歩行」「滞在中」のように、ふつうの言葉を使います。ボタンを凝った言葉にはしません
- 英文では、trode を動詞として使いません（今の過去形は trod です）
- 「端末の中だけ」とは書きません。電車の経路調べなど、オンにすると外へ問い合わせる設定があるためです

## ファイル

どれも SVG で、文字は輪郭にしてあります（書体を入れなくても同じに見えます）。

| ファイル | 中身 |
|---|---|
| [hero.svg](hero.svg) | 大きな見出しの画像。足あとが順に付く（端末で動きを減らす設定のときは、最初から全部出る） |
| [trode-icon.svg](../trode-icon.svg) | アイコン |
| [icon-shapes.svg](icon-shapes.svg) | 切り抜き・テーマアイコン・通知の形 |
| [wordmark-light.svg](wordmark-light.svg)・[wordmark-dark.svg](wordmark-dark.svg) | ロゴの文字（明るい地用・暗い地用） |
| [palette.svg](palette.svg) | 配色 |
| [tracks/](tracks) | 跡の形（手段ごとに、明るい地用と暗い地用） |
| [map-light.svg](map-light.svg)・[map-dark.svg](map-dark.svg) | 地図での見え方 |

アプリの中での色と形の定義は、`ui/theme/Color.kt`・`ui/theme/ActivityColors.kt`・`ui/track/TrackShape.kt` にあります。ここと違っていたら、コードのほうが正しい値です。
