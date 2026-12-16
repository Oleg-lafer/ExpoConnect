package com.leadspotting.expoconnect.service;

import java.util.Map;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;

/** QR codes as small SVG images (one path of dark squares), for the printable table check-in cards. */
public final class QrCodes {

	private QrCodes() {
	}

	public static String svg(String text) {
		BitMatrix m;
		try {
			m = new QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0,
					Map.of(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M, EncodeHintType.MARGIN, 2));
		} catch (WriterException e) {
			throw new IllegalStateException("QR code too long", e);
		}
		int w = m.getWidth();
		int h = m.getHeight();
		StringBuilder path = new StringBuilder();
		for (int y = 0; y < h; y++) {
			for (int x = 0; x < w; x++) {
				if (m.get(x, y)) {
					int run = 1;
					while (x + run < w && m.get(x + run, y)) {
						run++;
					}
					path.append('M').append(x).append(' ').append(y).append('h').append(run).append("v1h-").append(run).append('z');
					x += run - 1;
				}
			}
		}
		return "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 " + w + " " + h + "\" shape-rendering=\"crispEdges\">"
				+ "<rect width=\"100%\" height=\"100%\" fill=\"#fff\"/><path fill=\"#0B1D3A\" d=\"" + path + "\"/></svg>";
	}
}
