"""GS1 SGTIN-96 encoding / decoding (EPC Tag Data Standard).

Layout (96 bits):
    header(8)=0x30 | filter(3) | partition(3) | company prefix(M) | item reference(N) | serial(38)
"""
from __future__ import annotations

from dataclasses import dataclass

SGTIN96_HEADER = 0x30

# partition -> (company prefix bits, company prefix digits, item ref bits, item ref digits)
PARTITIONS = {
    0: (40, 12, 4, 1),
    1: (37, 11, 7, 2),
    2: (34, 10, 10, 3),
    3: (30, 9, 14, 4),
    4: (27, 8, 17, 5),
    5: (24, 7, 20, 6),
    6: (20, 6, 24, 7),
}
PREFIX_DIGITS_TO_PARTITION = {v[1]: k for k, v in PARTITIONS.items()}
MAX_SERIAL = (1 << 38) - 1


class EpcError(ValueError):
    pass


def gs1_check_digit(digits: str) -> int:
    """Check digit for a GTIN body (all digits except the check digit)."""
    total = 0
    for i, ch in enumerate(reversed(digits)):
        total += int(ch) * (3 if i % 2 == 0 else 1)
    return (10 - total % 10) % 10


def normalize_gtin(code: str) -> str:
    """Return a GTIN-14 from any code of 8-14 digits; validates the check digit.

    Codes whose leading zeros were stripped by another system (e.g. 11 or 12 digits instead of 13)
    are accepted: padding with zeros never changes the check digit.
    """
    code = code.strip()
    if not code.isdigit() or not 8 <= len(code) <= 14:
        raise EpcError(f"Not a GTIN: {code!r}")
    gtin14 = code.zfill(14)
    if gs1_check_digit(gtin14[:-1]) != int(gtin14[-1]):
        raise EpcError(f"Bad check digit in GTIN {code!r}")
    return gtin14


@dataclass(frozen=True)
class Sgtin:
    filter: int
    company_prefix: str
    item_reference: str  # includes the indicator digit as its first character
    serial: int

    @property
    def gtin14(self) -> str:
        body = self.item_reference[0] + self.company_prefix + self.item_reference[1:]
        return body + str(gs1_check_digit(body))

    @property
    def uri(self) -> str:
        return f"urn:epc:id:sgtin:{self.company_prefix}.{self.item_reference}.{self.serial}"


def decode_sgtin96(epc_hex: str) -> Sgtin:
    epc_hex = epc_hex.strip().replace(" ", "")
    if len(epc_hex) < 24:
        raise EpcError("EPC shorter than 96 bits")
    value = int(epc_hex[:24], 16)
    header = value >> 88
    if header != SGTIN96_HEADER:
        raise EpcError(f"Not SGTIN-96 (header 0x{header:02X})")
    filt = (value >> 85) & 0b111
    partition = (value >> 82) & 0b111
    if partition not in PARTITIONS:
        raise EpcError(f"Invalid partition {partition}")
    cp_bits, cp_digits, ir_bits, ir_digits = PARTITIONS[partition]
    cp = (value >> (38 + ir_bits)) & ((1 << cp_bits) - 1)
    ir = (value >> 38) & ((1 << ir_bits) - 1)
    serial = value & MAX_SERIAL
    cp_s, ir_s = str(cp).zfill(cp_digits), str(ir).zfill(ir_digits)
    if len(cp_s) > cp_digits or len(ir_s) > ir_digits:
        raise EpcError("Field overflow")
    return Sgtin(filt, cp_s, ir_s, serial)


def encode_sgtin96(gtin: str, company_prefix_len: int, serial: int, filter_value: int = 1) -> str:
    """Build a 24-hex-char SGTIN-96 EPC from a GTIN, the GS1 company prefix length (6-12) and a serial."""
    gtin14 = normalize_gtin(gtin)
    if company_prefix_len not in PREFIX_DIGITS_TO_PARTITION:
        raise EpcError("Company prefix length must be 6..12")
    if not 0 <= serial <= MAX_SERIAL:
        raise EpcError("Serial out of range for SGTIN-96")
    partition = PREFIX_DIGITS_TO_PARTITION[company_prefix_len]
    cp_bits, _, ir_bits, _ = PARTITIONS[partition]
    indicator = gtin14[0]
    cp = gtin14[1 : 1 + company_prefix_len]
    ir = indicator + gtin14[1 + company_prefix_len : 13]
    value = SGTIN96_HEADER
    value = (value << 3) | filter_value
    value = (value << 3) | partition
    value = (value << cp_bits) | int(cp)
    value = (value << ir_bits) | int(ir)
    value = (value << 38) | serial
    return f"{value:024X}"


def epc_to_gtin(epc_hex: str) -> str | None:
    """GTIN-14 for an SGTIN-96 EPC, or None for other schemes (look those up in epc_map)."""
    try:
        return decode_sgtin96(epc_hex).gtin14
    except EpcError:
        return None
