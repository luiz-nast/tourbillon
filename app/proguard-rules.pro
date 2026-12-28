# O ML Kit encontra partes de si mesmo por reflexão: os registradores de componentes declarados no
# manifesto e o criador do detector de rosto embutido (ThickFaceDetectorCreator). No modo completo do
# R8 (padrão do AGP 9), "-keep class X" sem membros não mantém o construtor. Sem estas regras,
# FaceDetection.getClient quebrava com NullPointerException ao abrir a câmera. Manter essas classes
# inteiras custa pouco perto dos ~8 MB do modelo nativo.
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.internal.mlkit_** { *; }

# A IA do celular (LiteRT-LM): a parte nativa chama de volta classes Kotlin dela pelo nome (JNI) e lê as
# mensagens por reflexão (Gson). Renomeadas ou cortadas pelo R8, o modelo não carregaria.
-keep class com.google.ai.edge.litertlm.** { *; }
-dontwarn com.google.ai.edge.litertlm.**

# O ouvido local (sherpa-onnx): a parte nativa lê os campos das classes de configuração pelo nome (JNI)
-keep class com.k2fsa.sherpa.onnx.** { *; }

# O ONNX Runtime (Rede.kt): o lado nativo acha as classes pelo nome
-keep class ai.onnxruntime.** { *; }
