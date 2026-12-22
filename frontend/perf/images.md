## #179 이미지 최적화

로고는 무손실 WebP로 128,215 → 18,982B, 기본 사진은 WebP로 41,457 → 28,668B가 됐다. 홈 첫 상품만 eager/high, 이후 카드는 lazy/auto다. 홈 전송량은 50.1%, Lighthouse LCP는 13.0% 감소했다. 두 폭에서 전체 캡처 크기는 유지됐다. 실제 업로드된 사진은 변환하지 않는다.

아래는 홈 첫 카드와 상세 모두 우선 로드한 실험이다. 상세 LCP가 2,033 → 2,268ms로 늘어 상세는 기존 lazy/auto로 복원했다. 복원 후 --detail-only 재측정은 2,036 / 2,125 / 2,036ms, 중앙값 2,036ms, 102,468B였다. 상세에서는 용량만 줄고 LCP는 기준선과 비슷했다.

```text
폭 화면 준비시간(ms) API횟수 FCP(ms) LCP(ms) CLS LCP요소
360 home 210 5 80 344 0.000 placeholder.webp
360 detail 344 5 72 336 0.000 placeholder.webp
360 transition 282 4 - - - -
360 analysis 326 4 72 328 0.000 P
390 home 207 5 80 328 0.000 placeholder.webp
390 detail 351 5 72 340 0.000 placeholder.webp
390 transition 281 4 - - - -
390 analysis 335 4 72 336 0.000 P

경로 Lighthouse점수(0~1) LCP(ms) CLS 전송량(B)
/ 0.97 2418 0.027 121156
/plants/1 0.96 2268 0.096 102485
/plants/1/analysis 0.80 2035 0.406 73424
```
