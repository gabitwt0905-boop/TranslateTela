# Tradutor de tela — como gerar o APK pelo GitHub

1. Crie uma conta grátis em github.com e clique em **New repository** (nome: tradutor-de-tela).
2. No repositório: **Add file → Upload files** e arraste TODO o conteúdo desta pasta (inclusive a pasta `.github`). Clique em **Commit changes**.
   - Se a pasta `.github` não subir: **Add file → Create new file**, digite `.github/workflows/build.yml` como nome e cole o conteúdo do arquivo build.yml.
3. Abra a aba **Actions**. A compilação começa sozinha e leva uns 5 a 10 minutos.
4. Quando ficar verde, clique na execução e baixe **tradutor-de-tela-apk** em *Artifacts*. Extraia o zip.
5. Instale o `app-debug.apk` no celular (permita "instalar apps de fontes desconhecidas").
6. Abra o app → Iniciar → permita "Exibir sobre outros apps" → Iniciar de novo → aceite a captura de tela.

Se a compilação falhar (bolinha vermelha), abra a execução, copie a mensagem de erro e me mande.
