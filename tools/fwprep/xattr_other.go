// SPDX-License-Identifier: GPL-3.0-or-later

//go:build !linux

package main

import "syscall"

const openNoFollowFlag = syscall.O_NOFOLLOW

func readGuestMetaXattrs(fd int) map[string][]byte {
	return nil
}

func setGuestMetaXattrs(fd int, xattrs map[string][]byte) error {
	return nil
}
