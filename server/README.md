# Trode Webhook 受信 + MCP サーバー（サンプル）

> **これはサンプルコード（参考実装）です。** アプリ（`app/`）の一部ではなく、アプリの動作にも必要ありません。
> Webhook の仕様は [docs/webhook.md](../docs/webhook.md) が正で、このディレクトリは「受け取った本文をどう保存し、
> どう読めばよいか」を示す例です。認証・永続化・可用性など本番での運用は想定していません。
> 自分の受信側を作るときの出発点として、コピーして書き換えて使ってください。
>
> テスト（`tests/`）は、サンプルがアプリの送る本文の形（`WebhookModels.kt`）とずれないことを確かめるために置いています。

アプリの Webhook（[docs/webhook.md](../docs/webhook.md)）を受け取って保存し、
Claude などの MCP クライアントからタイムラインを読めるようにする最小構成です。
Python 3.10 以上の標準ライブラリだけで動きます。

| ファイル | 役割 |
|---------|------|
| `receiver.py` | Webhook を受け取り、署名を検証して `data/<installationId>/` に保存する（`places.json`・`status.json`・`days/YYYY-MM-DD.json`） |
| `mcp_server.py` | 保存したデータを読む MCP サーバー（stdio） |
| `trode_store.py` | 署名の検証・保存・読み出し（両方で共通） |

## 1. 受信サーバーを起動する

```bash
cd server
export TRODE_WEBHOOK_SECRET=$(python3 -c "import secrets; print(secrets.token_hex(32))")
echo $TRODE_WEBHOOK_SECRET   # アプリの「署名シークレット」に同じ値を入れる
python3 receiver.py --port 8787
```

アプリの設定 → 外部連携:

1. 送信先URL: `http://<このPCのIPアドレス>:8787/webhook`（スマホと同じ Wi-Fi で）
2. 署名シークレット: 上で表示した値
3. 「テスト送信」→ ターミナルに `ping を受信しました` と出れば接続OK
4. 「Webhook で送信」をオン → 場所の一覧と、昨日・今日の分が届く
5. 過去の分も使いたければ「過去の記録を送る」

保存先は環境変数 `TRODE_DATA_DIR` で変えられます（既定は `server/data`）。

本文の `formatVersion` が `1` 以外（アプリの更新で形式が変わった）なら保存せず 202 で受け流し、欠けていれば 400 を返します。
テストは `cd server && python3 -m unittest discover -s tests -v` で実行できます（アプリの送信モデルとキー名が一致しているかも確かめます）。

## 2. MCP サーバーを登録する

Claude Code:

```bash
claude mcp add trode -e TRODE_DATA_DIR=/path/to/server/data -- python3 /path/to/server/mcp_server.py
```

Claude Desktop（`claude_desktop_config.json`）:

```json
{
  "mcpServers": {
    "trode": {
      "command": "python3",
      "args": ["/path/to/server/mcp_server.py"],
      "env": {"TRODE_DATA_DIR": "/path/to/server/data"}
    }
  }
}
```

提供するツール:

| ツール | 内容 | 聞き方の例 |
|-------|------|-----------|
| `current_status` | 今の滞在・移動といつからか。記録が止まっていればその旨も | 「今どこにいる？」「もう家を出た？」 |
| `list_days` | 日ごとの要約（手段別の時間と距離、自宅/職場/その他の滞在時間） | 「先週は何km歩いた？」「今月職場に何時間いた？」 |
| `get_day` | 1日分の滞在・移動（どこからどこへ。経路は `include_path` で） | 「昨日どこにいた？」 |
| `list_places` | 期間内の場所を合計滞在時間順に（種別で絞れる） | 「今月よく行った場所は？」 |
| `find_visits` | 場所の名前・住所で滞在を探す | 「最後にスタバに行ったのはいつ？」 |
| `find_journeys` | 滞在から滞在までの道のり（乗り換えをまとめる） | 「自宅から職場まで平均何分？」 |

場所の名前は最新の場所の一覧から引くので、アプリで名前を付け直すと過去の日にも反映されます。

## 次の一歩

- **インターネット越しに受ける**: `receiver.py` を HTTPS の後ろ（リバースプロキシ、Cloudflare Tunnel など）に置くか、
  同じ処理を Cloudflare Workers / Supabase Edge Functions などに移す。署名の検証コードは docs/webhook.md にあります
- **保存先を DB に**: 「場所」と「日（JSON 列）」の2テーブルで足ります（docs/webhook.md の「受信側の保存の例」）
- **MCP を本格的に**: 公式 SDK（`pip install mcp` の FastMCP）や、リモート MCP（Streamable HTTP）に置き換える。
  `mcp_server.py` のツール関数はそのまま使えます

このサンプルは手元での確認用です。インターネットに公開するときは HTTPS と署名シークレットを必ず使ってください。
