$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing

$data = Get-Content -Raw -Encoding UTF8 (Join-Path $PSScriptRoot 'outline-locations.json') | ConvertFrom-Json
$atlas = Get-Content -Raw -Encoding UTF8 (Join-Path $PSScriptRoot 'three-continents-atlas.html')
$source = [Drawing.Image]::FromFile((Join-Path $PSScriptRoot 'continents-outline-terrain.png'))
$canvas = [Drawing.Bitmap]::new([int]$data.width, [int]$data.depth, [Drawing.Imaging.PixelFormat]::Format24bppRgb)
$graphics = [Drawing.Graphics]::FromImage($canvas)
$resources = [Collections.Generic.List[IDisposable]]::new()

try {
    $graphics.SmoothingMode = [Drawing.Drawing2D.SmoothingMode]::AntiAlias
    $graphics.TextRenderingHint = [Drawing.Text.TextRenderingHint]::AntiAliasGridFit
    $graphics.DrawImageUnscaled($source, 0, 0)

    $border = [Drawing.Pen]::new([Drawing.Color]::FromArgb(180,255,235,172), 1.75)
    $roads = [Drawing.Pen]::new([Drawing.Color]::FromArgb(160,250,225,167), 1.7)
    $roads.DashStyle = [Drawing.Drawing2D.DashStyle]::Dash
    $ink = [Drawing.SolidBrush]::new([Drawing.Color]::FromArgb(250,21,29,31))
    $text = [Drawing.SolidBrush]::new([Drawing.Color]::FromArgb(255,246,234,200))
    $pinOutline = [Drawing.Pen]::new([Drawing.Color]::FromArgb(240,22,35,33), 2)
    $major = [Drawing.Font]::new('Malgun Gothic', 20, [Drawing.FontStyle]::Bold, [Drawing.GraphicsUnit]::Pixel)
    $small = [Drawing.Font]::new('Malgun Gothic', 14, [Drawing.FontStyle]::Bold, [Drawing.GraphicsUnit]::Pixel)
    foreach ($resource in $border,$roads,$ink,$text,$pinOutline,$major,$small) { $resources.Add($resource) }

    foreach ($edge in [regex]::Matches(([regex]::Match($atlas,'class="boundaries" d="([^"]+)"')).Groups[1].Value,'M(-?\d+) (-?\d+)([vh])6')) {
        $x = [int]$edge.Groups[1].Value
        $z = [int]$edge.Groups[2].Value
        if ($edge.Groups[3].Value -eq 'v') { $graphics.DrawLine($border,$x,$z,$x,($z+6)) }
        else { $graphics.DrawLine($border,$x,$z,($x+6),$z) }
    }
    $byId = @{}
    foreach ($point in $data.locations) { $byId[$point.id] = $point }
    foreach ($route in $data.planned_routes) {
        $a = $byId[$route[0]]
        $b = $byId[$route[1]]
        $graphics.DrawLine($roads,[int]$a.x,[int]$a.z,[int]$b.x,[int]$b.z)
    }
    foreach ($point in $data.locations) {
        if ($point.type -in 'resident','farmhouse','npc_hub') { continue }
        $radius = 4
        $color = [Drawing.Color]::Wheat
        if ($point.type -eq 'dungeon') { $color = [Drawing.Color]::Salmon; $radius = 3 }
        if ($point.type -in 'hazard','boss_spawn') { $color = [Drawing.Color]::DarkOrange; $radius = 5 }
        if ($point.type -eq 'capital' -or $point.id -eq 'test-hamlet') {
            $color = [Drawing.Color]::Gold
            $radius = 7
            $graphics.DrawString($point.name,$small,$ink,([single]($point.x+10)),([single]($point.z-12)))
            $graphics.DrawString($point.name,$small,$text,([single]($point.x+9)),([single]($point.z-13)))
        }
        $brush = [Drawing.SolidBrush]::new($color)
        $graphics.FillEllipse($brush,([int]$point.x-$radius),([int]$point.z-$radius),($radius*2),($radius*2))
        $graphics.DrawEllipse($pinOutline,([int]$point.x-$radius),([int]$point.z-$radius),($radius*2),($radius*2))
        $brush.Dispose()
    }
    foreach ($label in @(@('솔라리스',455,945),@('카엘룸',1560,863),@('애쉬벨',1035,109),@('↑ N',1727,38))) {
        $graphics.DrawString($label[0],$major,$ink,([single]($label[1]+1)),([single]($label[2]+2)))
        $graphics.DrawString($label[0],$major,$text,([single]$label[1]),([single]$label[2]))
    }
    $canvas.Save((Join-Path $PSScriptRoot 'continents-outline-map.png'),[Drawing.Imaging.ImageFormat]::Png)
}
finally {
    foreach ($resource in $resources) { $resource.Dispose() }
    $graphics.Dispose()
    $canvas.Dispose()
    $source.Dispose()
}
