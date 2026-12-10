# ==============================================================================
# tail-adb R8 Full Mode 最適化ルール
# ==============================================================================

# 積極的なインライン化・アクセス最適化・内部パッケージ集約を有効化
-optimizationpasses 5
-allowaccessmodification
-repackageclasses 'o'

# AndroidManifest 登録コンポーネント
-keep class net.ryuya_dev.tailadb.TailService { *; }
-keep class net.ryuya_dev.tailadb.BootReceiver { *; }
