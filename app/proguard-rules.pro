# 配布版（Release）では、使っていないコードを R8 で除く。

# 名前は変えない。ソースを公開しているので隠すものがなく、端末内のクラッシュログ・不具合の報告を、変換表なしでそのまま読める
-dontobfuscate
-keepattributes SourceFile,LineNumberTable
