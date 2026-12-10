package hub

// 极简 Android 二进制 XML（AXML）解析：只取 AndroidManifest.xml 里的
// package / android:versionCode / android:versionName。
//
// 为什么要自己解析：桌面端不能假设用户机器上装了 aapt（Windows 用户肯定没有），
// 而这三个字段又必须从 APK 里读出来写进 install.sh 的校验段。
//
// 结构（frameworks/base/libs/androidfw/ResourceTypes.h）：
//   ResChunk_header{type,headerSize,size}
//   RES_XML_TYPE(0x0003) → 里层依次是 RES_STRING_POOL_TYPE(0x0001) /
//   RES_XML_RESOURCE_MAP_TYPE(0x0180) / RES_XML_START_ELEMENT_TYPE(0x0102) …
// 属性名要先经资源映射表换成资源 ID（0x0101021b = versionCode，0x0101021c = versionName），
// 因为不同固件/aapt 版本给属性写的字符串可能是 "versionCode" 也可能是别名。

import (
	"encoding/binary"
	"errors"
	"fmt"
	"strings"
)

const (
	chunkXML          = 0x0003
	chunkStringPool   = 0x0001
	chunkResourceMap  = 0x0180
	chunkStartElement = 0x0102

	attrVersionCode = 0x0101021b
	attrVersionName = 0x0101021c

	typeString    = 0x03
	typeIntDec    = 0x10
	typeIntHex    = 0x11
	typeReference = 0x01
)

// ManifestInfo 是 install.sh 需要的三个字段。
type ManifestInfo struct {
	Package     string
	VersionCode int
	VersionName string
}

type stringPool struct {
	utf8    bool
	count   int
	offsets []uint32
	blob    []byte // 从字符串数据区起点开始
}

func (p *stringPool) at(index int) string {
	if index < 0 || index >= p.count || index >= len(p.offsets) {
		return ""
	}
	offset := int(p.offsets[index])
	if offset < 0 || offset >= len(p.blob) {
		return ""
	}
	data := p.blob[offset:]
	if p.utf8 {
		// 两段变长长度（UTF-16 长度 + UTF-8 长度），各自 1 或 2 字节。
		if len(data) < 2 {
			return ""
		}
		n := int(data[0])
		skip := 1
		if n&0x80 != 0 {
			if len(data) < 3 {
				return ""
			}
			n = ((n & 0x7f) << 8) | int(data[1])
			skip = 2
		}
		data = data[skip:]
		if len(data) < 1 {
			return ""
		}
		length := int(data[0])
		skip = 1
		if length&0x80 != 0 {
			if len(data) < 2 {
				return ""
			}
			length = ((length & 0x7f) << 8) | int(data[1])
			skip = 2
		}
		data = data[skip:]
		if length > len(data) {
			length = len(data)
		}
		return string(data[:length])
	}
	if len(data) < 2 {
		return ""
	}
	length := int(binary.LittleEndian.Uint16(data))
	data = data[2:]
	if length*2 > len(data) {
		length = len(data) / 2
	}
	runes := make([]uint16, length)
	for i := 0; i < length; i++ {
		runes[i] = binary.LittleEndian.Uint16(data[i*2:])
	}
	return strings.TrimRight(string(utf16ToString(runes)), "\x00")
}

func utf16ToString(in []uint16) string {
	out := make([]rune, 0, len(in))
	for i := 0; i < len(in); i++ {
		r := rune(in[i])
		if r >= 0xD800 && r <= 0xDBFF && i+1 < len(in) {
			r2 := rune(in[i+1])
			if r2 >= 0xDC00 && r2 <= 0xDFFF {
				out = append(out, 0x10000+(r-0xD800)<<10+(r2-0xDC00))
				i++
				continue
			}
		}
		out = append(out, r)
	}
	return string(out)
}

// ParseManifest 解析 APK 内 AndroidManifest.xml 的原始字节。
func ParseManifest(data []byte) (*ManifestInfo, error) {
	if len(data) < 8 {
		return nil, errors.New("manifest 太短")
	}
	if binary.LittleEndian.Uint16(data) != chunkXML {
		return nil, errors.New("不是二进制 XML（RES_XML_TYPE 缺失）")
	}
	headerSize := int(binary.LittleEndian.Uint16(data[2:]))
	total := int(binary.LittleEndian.Uint32(data[4:]))
	if total > len(data) || headerSize > len(data) {
		return nil, errors.New("manifest 长度不合法")
	}

	var pool *stringPool
	var resMap []uint32
	info := &ManifestInfo{}

	pos := headerSize
	for pos+8 <= total {
		ctype := binary.LittleEndian.Uint16(data[pos:])
		chdr := int(binary.LittleEndian.Uint16(data[pos+2:]))
		csize := int(binary.LittleEndian.Uint32(data[pos+4:]))
		if csize < 8 || pos+csize > total || chdr < 8 || chdr > csize {
			return nil, errors.New("chunk 越界")
		}
		body := data[pos:]

		switch ctype {
		case chunkStringPool:
			p, err := parseStringPool(body[:csize])
			if err != nil {
				return nil, err
			}
			pool = p
		case chunkResourceMap:
			n := (csize - chdr) / 4
			resMap = make([]uint32, n)
			for i := 0; i < n; i++ {
				resMap[i] = binary.LittleEndian.Uint32(body[chdr+i*4:])
			}
		case chunkStartElement:
			if pool == nil {
				return nil, errors.New("start element 在 string pool 之前")
			}
			name := pool.at(int(binary.LittleEndian.Uint32(body[chdr+4:])))
			if name != "manifest" {
				pos += csize
				continue
			}
			attrStart := int(binary.LittleEndian.Uint16(body[chdr+8:]))
			attrSize := int(binary.LittleEndian.Uint16(body[chdr+10:]))
			attrCount := int(binary.LittleEndian.Uint16(body[chdr+12:]))
			if attrSize < 20 {
				return nil, errors.New("attribute 尺寸不合法")
			}
			base := chdr + attrStart
			for i := 0; i < attrCount; i++ {
				off := base + i*attrSize
				if off+20 > csize {
					break
				}
				nameIdx := int(binary.LittleEndian.Uint32(body[off+4:]))
				rawIdx := int(binary.LittleEndian.Uint32(body[off+8:]))
				dataType := body[off+15]
				value := int32(binary.LittleEndian.Uint32(body[off+16:]))

				attrName := ""
				if nameIdx < len(resMap) {
					switch resMap[nameIdx] {
					case attrVersionCode:
						if dataType == typeIntDec || dataType == typeIntHex {
							info.VersionCode = int(value)
						}
						continue
					case attrVersionName:
						if dataType == typeString {
							info.VersionName = pool.at(int(value))
						} else if rawIdx >= 0 {
							info.VersionName = pool.at(rawIdx)
						}
						continue
					}
				}
				attrName = pool.at(nameIdx)
				if attrName == "package" {
					if dataType == typeString {
						info.Package = pool.at(int(value))
					} else if rawIdx >= 0 {
						info.Package = pool.at(rawIdx)
					}
					continue
				}
				_ = typeReference
			}
			if info.Package == "" {
				return nil, errors.New("manifest 里没有 package 属性")
			}
			return info, nil
		}
		pos += csize
	}
	return nil, fmt.Errorf("没有找到 <manifest> 元素（字符串池=%v）", pool != nil)
}

func parseStringPool(chunk []byte) (*stringPool, error) {
	if len(chunk) < 28 {
		return nil, errors.New("string pool 太短")
	}
	hdr := int(binary.LittleEndian.Uint16(chunk[2:]))
	size := int(binary.LittleEndian.Uint32(chunk[4:]))
	if size > len(chunk) {
		size = len(chunk)
	}
	count := int(binary.LittleEndian.Uint32(chunk[8:]))
	flags := binary.LittleEndian.Uint32(chunk[16:])
	stringsStart := int(binary.LittleEndian.Uint32(chunk[20:]))
	if hdr > size || stringsStart > size {
		return nil, errors.New("string pool 头不合法")
	}
	offsets := make([]uint32, 0, count)
	for i := 0; i < count; i++ {
		at := hdr + i*4
		if at+4 > size {
			break
		}
		offsets = append(offsets, binary.LittleEndian.Uint32(chunk[at:]))
	}
	return &stringPool{
		utf8:    flags&0x100 != 0,
		count:   len(offsets),
		offsets: offsets,
		blob:    chunk[stringsStart:size],
	}, nil
}
