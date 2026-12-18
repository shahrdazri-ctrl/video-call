"""Regression checks for the Android release ELF page-size gate."""
import struct
import unittest

from verify_release_shrinking import supports_16k_pages


def library(*segments: tuple[int, int, int]) -> bytes:
    data = bytearray(64)
    data[:6] = b"\x7fELF\x02\x01"
    struct.pack_into("<Q", data, 32, 64)
    struct.pack_into("<HH", data, 54, 56, len(segments))
    for offset, address, alignment in segments:
        data += struct.pack("<II6Q", 1, 4, offset, address, 0, 4096, 4096, alignment)
    return bytes(data)


class NativeAlignmentTest(unittest.TestCase):
    def test_accepts_larger_pages_and_matching_page_offsets(self):
        self.assertTrue(supports_16k_pages(library((0, 0, 65536), (512, 16896, 16384))))

    def test_checks_every_load_segment(self):
        self.assertFalse(supports_16k_pages(library((0, 0, 16384), (4096, 8192, 4096))))
        self.assertFalse(supports_16k_pages(library((0, 4096, 16384))))

    def test_rejects_empty_or_truncated_input(self):
        self.assertFalse(supports_16k_pages(b""))
        self.assertFalse(supports_16k_pages(library()))
        self.assertFalse(supports_16k_pages(library((0, 0, 16384))[:-1]))


if __name__ == "__main__":
    unittest.main()
