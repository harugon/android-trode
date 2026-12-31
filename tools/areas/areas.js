// 州・県の符号（ISO 3166-2）→ 施設データを分けるときの地方。インドネシアは島、トルコは地理的な7地方
// 使うのは simplify.sh だけ。地方の符号は国の2文字と、この中だけの2文字（例: ID-JW）
exports.areaOf = (() => {
  const groups = {
    'ID-JW': 'BT JB JI JK JT YO', 'ID-SM': 'AC SU SB RI JA SS BE LA BB KR', 'ID-BA': 'BA', 'ID-KA': 'KB KI KS KT KU',
    'ID-SL': 'GO SA SG SN SR ST', 'ID-NU': 'NB NT', 'ID-ML': 'MA MU', 'ID-PP': 'PA PB PD PE PS PT',
    'TR-MR': '10 11 16 17 22 34 39 41 54 59 77', 'TR-EG': '03 09 20 35 43 45 48 64', 'TR-MD': '01 07 15 31 32 33 46 80',
    'TR-CA': '06 18 26 38 40 42 50 51 58 66 68 70 71', 'TR-BS': '05 08 14 19 28 29 37 52 53 55 57 60 61 67 69 74 78 81',
    'TR-EA': '04 12 13 23 24 25 30 36 44 49 62 65 75 76', 'TR-SE': '02 21 27 47 56 63 72 73 79'
  }
  const areas = {}
  for (const [area, codes] of Object.entries(groups)) for (const code of codes.split(' ')) areas[area.slice(0, 3) + code] = area
  return iso => iso.startsWith('TL-') ? 'TL-TL' : areas[iso]
})()
