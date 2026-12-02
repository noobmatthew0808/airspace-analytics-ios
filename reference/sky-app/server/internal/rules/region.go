package rules

import "fmt"

// Region limits a rule to an area: one circle or one polygon. A rule without a region
// matches anywhere. An aircraft without a position never matches a rule with a region.
type Region struct {
	Type     string       `json:"type"`                // "circle" or "polygon"
	Center   *[2]float64  `json:"center,omitempty"`    // circle: [lat, lon]
	RadiusKm float64      `json:"radius_km,omitempty"` // circle
	Points   [][2]float64 `json:"points,omitempty"`    // polygon: [[lat, lon], ...], not closed
}

const (
	maxRadiusKm   = 2000
	maxPolyPoints = 500
)

func validLatLon(p [2]float64) bool {
	return p[0] >= -90 && p[0] <= 90 && p[1] >= -180 && p[1] <= 180
}

// compileRegion validates the region and returns a test for an aircraft's position.
func compileRegion(r *Region) (func(lat, lon float64) bool, error) {
	switch r.Type {
	case "circle":
		if r.Center == nil || !validLatLon(*r.Center) {
			return nil, fmt.Errorf("region: circle needs a valid center [lat, lon]")
		}
		if r.RadiusKm <= 0 || r.RadiusKm > maxRadiusKm {
			return nil, fmt.Errorf("region: radius must be between 0 and %d km", maxRadiusKm)
		}
		c, rad := *r.Center, r.RadiusKm
		return func(lat, lon float64) bool { return haversineKm(c[0], c[1], lat, lon) <= rad }, nil
	case "polygon":
		if len(r.Points) < 3 {
			return nil, fmt.Errorf("region: a polygon needs at least 3 points")
		}
		if len(r.Points) > maxPolyPoints {
			return nil, fmt.Errorf("region: a polygon can have at most %d points", maxPolyPoints)
		}
		for _, p := range r.Points {
			if !validLatLon(p) {
				return nil, fmt.Errorf("region: point %v is not a valid [lat, lon]", p)
			}
		}
		pts := append([][2]float64(nil), r.Points...)
		return func(lat, lon float64) bool { return inPolygon(pts, lat, lon) }, nil
	}
	return nil, fmt.Errorf("region: type must be \"circle\" or \"polygon\", not %q", r.Type)
}

// inPolygon is the even-odd ray casting test on plain lat/lon. Fine for areas of a few
// hundred km that don't cross the antimeridian or a pole.
func inPolygon(pts [][2]float64, lat, lon float64) bool {
	in := false
	for i, j := 0, len(pts)-1; i < len(pts); j, i = i, i+1 {
		yi, xi := pts[i][0], pts[i][1]
		yj, xj := pts[j][0], pts[j][1]
		if (yi > lat) != (yj > lat) && lon < (xj-xi)*(lat-yi)/(yj-yi)+xi {
			in = !in
		}
	}
	return in
}

// ValidateRegion checks a region without compiling a rule around it.
func ValidateRegion(r *Region) error {
	_, err := compileRegion(r)
	return err
}
