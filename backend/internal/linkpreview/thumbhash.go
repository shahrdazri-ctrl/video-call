package linkpreview

import (
	"fmt"
	"image"
	"math"
)

// maxThumbSide is ThumbHash's input bound: images are downscaled to fit 100x100 before encoding.
const maxThumbSide = 100

// ThumbHash encodes w*h RGBA pixels (straight alpha, w,h ≤ 100) into a ThumbHash
// (https://evanw.github.io/thumbhash/), byte-for-byte the reference encoder.
func ThumbHash(w, h int, rgba []byte) ([]byte, error) {
	if w < 1 || h < 1 || w > maxThumbSide || h > maxThumbSide {
		return nil, fmt.Errorf("thumbhash: %dx%d does not fit in 100x100", w, h)
	}
	if len(rgba) != w*h*4 {
		return nil, fmt.Errorf("thumbhash: want %d bytes of RGBA, got %d", w*h*4, len(rgba))
	}
	n := w * h
	var avgR, avgG, avgB, avgA float64
	for i, j := 0, 0; i < n; i, j = i+1, j+4 {
		alpha := float64(rgba[j+3]) / 255
		avgR += alpha / 255 * float64(rgba[j])
		avgG += alpha / 255 * float64(rgba[j+1])
		avgB += alpha / 255 * float64(rgba[j+2])
		avgA += alpha
	}
	if avgA > 0 {
		avgR /= avgA
		avgG /= avgA
		avgB /= avgA
	}
	hasAlpha := avgA < float64(n)
	lLimit := 7.0
	if hasAlpha {
		lLimit = 5
	}
	longest := float64(max(w, h))
	lx := max(1, int(round(lLimit*float64(w)/longest)))
	ly := max(1, int(round(lLimit*float64(h)/longest)))
	l := make([]float64, n)
	p := make([]float64, n)
	q := make([]float64, n)
	a := make([]float64, n)
	for i, j := 0, 0; i < n; i, j = i+1, j+4 {
		alpha := float64(rgba[j+3]) / 255
		r := avgR*(1-alpha) + alpha/255*float64(rgba[j])
		g := avgG*(1-alpha) + alpha/255*float64(rgba[j+1])
		b := avgB*(1-alpha) + alpha/255*float64(rgba[j+2])
		l[i] = (r + g + b) / 3
		p[i] = (r+g)/2 - b
		q[i] = r - g
		a[i] = alpha
	}
	encode := func(channel []float64, nx, ny int) (dc float64, ac []float64, scale float64) {
		fx := make([]float64, w)
		for cy := 0; cy < ny; cy++ {
			for cx := 0; cx*ny < nx*(ny-cy); cx++ {
				for x := 0; x < w; x++ {
					fx[x] = math.Cos(math.Pi / float64(w) * float64(cx) * (float64(x) + 0.5))
				}
				f := 0.0
				for y := 0; y < h; y++ {
					fy := math.Cos(math.Pi / float64(h) * float64(cy) * (float64(y) + 0.5))
					for x := 0; x < w; x++ {
						f += channel[x+y*w] * fx[x] * fy
					}
				}
				f /= float64(n)
				if cx > 0 || cy > 0 {
					ac = append(ac, f)
					scale = math.Max(scale, math.Abs(f))
				} else {
					dc = f
				}
			}
		}
		if scale > 0 {
			for i := range ac {
				ac[i] = 0.5 + 0.5/scale*ac[i]
			}
		}
		return dc, ac, scale
	}
	lDC, lAC, lScale := encode(l, max(3, lx), max(3, ly))
	pDC, pAC, pScale := encode(p, 3, 3)
	qDC, qAC, qScale := encode(q, 3, 3)
	var aDC, aScale float64
	var aAC []float64
	if hasAlpha {
		aDC, aAC, aScale = encode(a, 5, 5)
	}
	isLandscape := w > h
	header24 := int(round(63*lDC)) | int(round(31.5+31.5*pDC))<<6 | int(round(31.5+31.5*qDC))<<12 |
		int(round(31*lScale))<<18 | boolBit(hasAlpha)<<23
	sideL := lx
	if isLandscape {
		sideL = ly
	}
	header16 := sideL | int(round(63*pScale))<<3 | int(round(63*qScale))<<9 | boolBit(isLandscape)<<15
	hash := []byte{byte(header24), byte(header24 >> 8), byte(header24 >> 16), byte(header16), byte(header16 >> 8)}
	if hasAlpha {
		hash = append(hash, byte(int(round(15*aDC))|int(round(15*aScale))<<4))
	}
	acStart := len(hash)
	channels := [][]float64{lAC, pAC, qAC}
	if hasAlpha {
		channels = append(channels, aAC)
	}
	index := 0
	for _, ac := range channels {
		for _, f := range ac {
			pos := acStart + index>>1
			for len(hash) <= pos {
				hash = append(hash, 0)
			}
			hash[pos] |= byte(int(round(15*f)) << ((index & 1) << 2))
			index++
		}
	}
	return hash, nil
}

// ImageThumbHash downsamples img (box filter) to fit 100x100 and returns its ThumbHash and original size.
func ImageThumbHash(img image.Image) (hash []byte, width, height int, err error) {
	b := img.Bounds()
	width, height = b.Dx(), b.Dy()
	if width < 1 || height < 1 {
		return nil, 0, 0, fmt.Errorf("thumbhash: empty image")
	}
	scale := math.Min(1, float64(maxThumbSide)/float64(max(width, height)))
	tw := max(1, int(math.Round(float64(width)*scale)))
	th := max(1, int(math.Round(float64(height)*scale)))
	rgba := make([]byte, 0, tw*th*4)
	for ty := 0; ty < th; ty++ {
		y0, y1 := b.Min.Y+ty*height/th, b.Min.Y+(ty+1)*height/th
		for tx := 0; tx < tw; tx++ {
			x0, x1 := b.Min.X+tx*width/tw, b.Min.X+(tx+1)*width/tw
			var sr, sg, sb, sa, count uint64
			for y := y0; y < max(y1, y0+1); y++ {
				for x := x0; x < max(x1, x0+1); x++ {
					// RGBA() is alpha-premultiplied 16-bit; un-premultiply to straight 8-bit.
					r, g, bl, al := img.At(x, y).RGBA()
					if al > 0 {
						sr += uint64(r) * 0xffff / uint64(al)
						sg += uint64(g) * 0xffff / uint64(al)
						sb += uint64(bl) * 0xffff / uint64(al)
					}
					sa += uint64(al)
					count++
				}
			}
			rgba = append(rgba, byte(sr/count>>8), byte(sg/count>>8), byte(sb/count>>8), byte(sa/count>>8))
		}
	}
	hash, err = ThumbHash(tw, th, rgba)
	return hash, width, height, err
}

// round matches JavaScript's Math.round (half rounds up), which the reference encoder uses.
func round(x float64) float64 { return math.Floor(x + 0.5) }

func boolBit(b bool) int {
	if b {
		return 1
	}
	return 0
}
