# KLIQ Cleaner

A small program for a computer at home. It takes a provider's channel list and EPG, keeps the countries you choose, and gives you a link to each for KLIQ TV or any other player.

1. Start it. A page opens at `http://localhost:8787`.
2. Enter your Xtream login, or your playlist and EPG links.
3. Tick your countries and press **Clean my lists**.
4. Copy the links into your player. Allow the program through the Windows firewall for private networks if it asks.

The links work on the home network while the program runs. It fetches both files again every eight hours, and keeps the last good ones when the provider fails. If the computer gets another address from the router, the links change with it, so reserve its address in the router.

The login is saved in the user's settings folder, readable by that user only, and is sent only to the provider. The settings page opens only on the computer itself. The channel list contains the login, as every playlist does. The channel list holds live channels only.

Not tried yet on a Windows or Mac computer, or with a real provider.

## Build

    go test ./...
    GOOS=windows GOARCH=amd64 CGO_ENABLED=0 go build -trimpath -ldflags "-s -w" -o KLIQ-Cleaner.exe .

`country.go` follows the app's rules in `core/.../category/Categories.kt`, and `country_test.go` holds the same cases as the app's `CountryTest`. Change both together.
