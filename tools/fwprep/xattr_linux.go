// SPDX-License-Identifier: GPL-3.0-or-later

//go:build linux

package main

import "golang.org/x/sys/unix"

const openNoFollowFlag = unix.O_NOFOLLOW

func readGuestMetaXattrs(fd int) map[string][]byte {
	var saved map[string][]byte
	var buf [64]byte
	for _, name := range guestMetaXattrs {
		n, err := unix.Fgetxattr(fd, name, buf[:])
		if err != nil || n <= 0 {
			continue
		}
		if saved == nil {
			saved = make(map[string][]byte, len(guestMetaXattrs))
		}
		saved[name] = append([]byte(nil), buf[:n]...)
	}
	return saved
}

func setGuestMetaXattrs(fd int, xattrs map[string][]byte) error {
	for name, val := range xattrs {
		if err := unix.Fsetxattr(fd, name, val, 0); err != nil &&
			err != unix.ENOTSUP && err != unix.EOPNOTSUPP && err != unix.ENOSYS {
			return err
		}
	}
	return nil
}
