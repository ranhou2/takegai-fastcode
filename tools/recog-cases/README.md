# 识别规则桌面端回归用例

不用模拟器：CodeExtractor / CodeMeta 是纯 Java，直接 javac + java 跑。

    javac -d .tmp_javatest -encoding UTF-8 \
        app/src/full/java/com/takegai/fastcode/code/CodeExtractor.java \
        app/src/full/java/com/takegai/fastcode/code/CodeMeta.java \
        tools/recog-cases/T2.java
    java -Dfile.encoding=UTF-8 -cp .tmp_javatest T2

期望 7 条全 PASS。用例覆盖：发件商标签前缀（【中通快递】）、紧挨两家串名
（圆通顺丰驿站→顺丰）、纯驿站、EMS、一行多码两家归属、无品牌返回空。
