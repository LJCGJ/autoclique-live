-keep class com.autoclique.live.service.ClickAccessibilityService { *; }

# Mantem nomes de arquivo e numeros de linha nos relatorios de falha da Play
# (o mapping.txt desfaz a ofuscacao dos nomes de classes e metodos).
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
