#!/usr/bin/env bash
set -euo pipefail

BASE_URL="${1:-http://localhost:8080}"
ALICE="demo-token-alice"
BOB="demo-token-bob"
CHLOE="demo-token-chloe"
ERRORS=0

check() {
    local desc="$1" expected="$2" actual="$3"
    if [ "$expected" = "$actual" ]; then
        echo "  ✓ $desc"
    else
        echo "  ✗ $desc: expected=$expected actual=$actual"
        ERRORS=$((ERRORS + 1))
    fi
}

echo "=== Order Matching Engine Demo ==="
echo "Base URL: $BASE_URL"
echo ""

echo "Step 1: Alice sells A, 5 lots at 100.00"
A=$(curl -s -X POST "$BASE_URL/api/v1/orders" \
    -H "Content-Type: application/json" \
    -H "Authorization: Bearer $ALICE" \
    -H "Idempotency-Key: demo-A" \
    -d '{"symbol":"ALPHA-USD","side":"SELL","type":"LIMIT","price":"100.00","quantity":5}')
check "A status=OPEN" "OPEN" "$(echo "$A" | python3 -c 'import sys,json;print(json.load(sys.stdin)["status"])')"
check "A trades=0" "0" "$(echo "$A" | python3 -c 'import sys,json;print(len(json.load(sys.stdin)["trades"]))')"

echo ""
echo "Step 2: Bob sells B, 4 lots at 100.00"
B=$(curl -s -X POST "$BASE_URL/api/v1/orders" \
    -H "Content-Type: application/json" \
    -H "Authorization: Bearer $BOB" \
    -H "Idempotency-Key: demo-B" \
    -d '{"symbol":"ALPHA-USD","side":"SELL","type":"LIMIT","price":"100.00","quantity":4}')
check "B status=OPEN" "OPEN" "$(echo "$B" | python3 -c 'import sys,json;print(json.load(sys.stdin)["status"])')"

echo ""
echo "Step 3: Alice sells C, 3 lots at 101.00"
C=$(curl -s -X POST "$BASE_URL/api/v1/orders" \
    -H "Content-Type: application/json" \
    -H "Authorization: Bearer $ALICE" \
    -H "Idempotency-Key: demo-C" \
    -d '{"symbol":"ALPHA-USD","side":"SELL","type":"LIMIT","price":"101.00","quantity":3}')
check "C status=OPEN" "OPEN" "$(echo "$C" | python3 -c 'import sys,json;print(json.load(sys.stdin)["status"])')"

echo ""
echo "Step 4: Chloe buys D, 7 lots limited at 101.00"
D=$(curl -s -X POST "$BASE_URL/api/v1/orders" \
    -H "Content-Type: application/json" \
    -H "Authorization: Bearer $CHLOE" \
    -H "Idempotency-Key: demo-D" \
    -d '{"symbol":"ALPHA-USD","side":"BUY","type":"LIMIT","price":"101.00","quantity":7}')
check "D status=FILLED" "FILLED" "$(echo "$D" | python3 -c 'import sys,json;print(json.load(sys.stdin)["status"])')"
check "D filled=7" "7" "$(echo "$D" | python3 -c 'import sys,json;print(json.load(sys.stdin)["filledQuantity"])')"
check "D trades=2" "2" "$(echo "$D" | python3 -c 'import sys,json;print(len(json.load(sys.stdin)["trades"]))')"

echo ""
echo "Step 5: Chloe buys E, 6 lots MARKET"
E=$(curl -s -X POST "$BASE_URL/api/v1/orders" \
    -H "Content-Type: application/json" \
    -H "Authorization: Bearer $CHLOE" \
    -H "Idempotency-Key: demo-E" \
    -d '{"symbol":"ALPHA-USD","side":"BUY","type":"MARKET","quantity":6}')
check "E status=EXPIRED" "EXPIRED" "$(echo "$E" | python3 -c 'import sys,json;print(json.load(sys.stdin)["status"])')"
check "E filled=5" "5" "$(echo "$E" | python3 -c 'import sys,json;print(json.load(sys.stdin)["filledQuantity"])')"
check "E expired=1" "1" "$(echo "$E" | python3 -c 'import sys,json;print(json.load(sys.stdin)["expiredQuantity"])')"

echo ""
echo "Step 6: Idempotency - replay E"
E2=$(curl -s -X POST "$BASE_URL/api/v1/orders" \
    -H "Content-Type: application/json" \
    -H "Authorization: Bearer $CHLOE" \
    -H "Idempotency-Key: demo-E" \
    -d '{"symbol":"ALPHA-USD","side":"BUY","type":"MARKET","quantity":6}')
check "Idempotent replay same result" "EXPIRED" "$(echo "$E2" | python3 -c 'import sys,json;print(json.load(sys.stdin)["status"])')"

echo ""
echo "Step 7: Check empty book"
BOOK=$(curl -s "$BASE_URL/api/v1/books/ALPHA-USD?depth=10")
echo "  Book: $BOOK"

echo ""
if [ $ERRORS -eq 0 ]; then
    echo "=== ALL CHECKS PASSED ==="
    exit 0
else
    echo "=== $ERRORS CHECK(S) FAILED ==="
    exit 1
fi
