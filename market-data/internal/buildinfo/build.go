// Package buildinfo exposes the monorepo release tag and commit embedded by CI.
package buildinfo

import "runtime"

var Version = "dev"
var Revision = "unknown"

const API = "1.8.0"

type Info struct {
	Version  string `json:"version"`
	Revision string `json:"revision"`
	Go       string `json:"goVersion"`
	API      string `json:"apiVersion"`
}

func Current() Info { return Info{Version, Revision, runtime.Version(), API} }
