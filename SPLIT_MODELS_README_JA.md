# AIモデル分割版
ブラウザーでアップロードするため、AIモデルを1ファイル20,000,000バイト以下に分割しています。
ZIPを解凍し、フォルダー階層を保って全ファイル（.github を含む）をリポジトリ直下にアップロードしてください。
GitHub Actions は tools/restore_models.py を実行し、SHA-256とサイズを照合して元のモデルを復元します。
手動でGradleを実行する場合は先に python3 tools/restore_models.py を実行してください。
アプリのJavaコード・モデル内容は変更していません。
