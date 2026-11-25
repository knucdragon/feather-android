# 서명 키 (암호화)

- `release.enc` — 깃털 안드로이드 서명 키(keystore)와 그 비밀번호를 묶어 AES-256(PBKDF2 60만 회)으로 암호화한 파일
- 풀 때 쓰는 암호는 저장소에 없음 → GitHub 저장소 **Settings › Secrets and variables › Actions** 의 `FB_SIGN_PASS` 에만 둠
- 빌드(`.github/workflows/build.yml`)가 비밀값이 있을 때만 풀어서 서명하고, 끝나면 지움. 없으면 디버그 키로 서명
- 인증서 SHA-256: `55:D9:87:46:AB:C7:3D:63:AD:FF:50:DC:B6:A7:01:4F:71:76:33:D4:9B:DB:E0:E9:AA:99:D6:07:C3:19:44:49`
- 이 키를 잃어버리면 이미 설치한 깃털을 업데이트할 수 없음 (지우고 다시 설치해야 함)
