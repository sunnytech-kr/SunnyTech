## #178 기준선

두 폭 모두 상세에서 분석으로 이동할 때 상세·분석·발전량·가격을 각각 한 번 더 요청했다. 360px 분석 직행의 준비 시간은 요소 탐색 대기로 LCP보다 크게 늦어졌다. 직행 비교에는 LCP를 사용한다.

```text
폭 화면 준비시간(ms) API횟수 FCP(ms) LCP(ms) CLS LCP요소
360 home 210 5 88 348 0.000 placeholder.jpg
360 detail 344 5 68 340 0.000 placeholder.jpg
360 transition 281 4 - - - -
360 analysis 827 4 72 328 0.000 P
390 home 205 5 80 356 0.000 placeholder.jpg
390 detail 344 5 68 344 0.000 placeholder.jpg
390 transition 282 4 - - - -
390 analysis 343 4 68 332 0.000 P

경로 Lighthouse점수(0~1) LCP(ms) CLS 전송량(B)
/ 0.95 2780 0.027 243017
/plants/1 0.97 2033 0.096 115137
/plants/1/analysis 0.80 2036 0.406 73287
```
