package main

import (
	"math/rand"
	"fmt"
	"net/http"

	chi "github.com/go-chi/chi/v5"
	"github.com/go-chi/chi/v5/middleware"
)

func main() {
	r := chi.NewRouter()
	fmt.Println("Sample application is starting...")
	r.Use(middleware.Logger)
	r.Get("/", HandleHomePage)
	r.Get("/job", HandlerToAddJob)
	http.ListenAndServe(":3000", r)
	fmt.Println("Application started at port 3000.")
}

func HandlerToAddJob(w http.ResponseWriter, r *http.Request){
	fmt.Println("Requested to get the job in DB")
	w.Write([]byte(fmt.Sprintf("job created and this is the jobId : %v", rand.Intn(1000000))))
}

func HandleHomePage(w http.ResponseWriter, r *http.Request){
	fmt.Println("Hitting endpoint for Home.")
	w.Write([]byte("Return contents for home page."))
}