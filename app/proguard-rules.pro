# ==============================================================================
# SIM Pilot R8 最適化ルール
# ==============================================================================

# 積極的なインライン化・アクセス最適化・内部パッケージ集約を有効化
-optimizationpasses 5
-allowaccessmodification
-repackageclasses 'o'

# Shizuku が別プロセスでクラス名からリフレクション生成する UserService と AIDL を保持
-keep class dev.simpilot.ShellUserService { public <init>(...); *; }
-keep interface dev.simpilot.IShellService { *; }
-keep class dev.simpilot.IShellService$Stub { *; }
-keep class dev.simpilot.IShellService$Stub$Proxy { *; }

# Shizuku の Binder・AIDL・Provider を保持
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }
